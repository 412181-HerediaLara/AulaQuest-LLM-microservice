package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Fondos por proveedor ({@code llm.ai_provider_funds}), append-only. */
@Repository
public class AiProviderFundsRepository implements AiProviderFundsPort {
  /** Columnas de una carga de fondos. */
  private static final String COLUMNS =
      "id, provider_key, amount_usd, reason, created_by, created_at";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Organization of the request, which owns the global and course keys it sees. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam acceso JDBC
   * @param organizationsParam organization of the request */
  public AiProviderFundsRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public void append(ProviderFundsEntry entry) {
    jdbc.update(
        "insert into llm.ai_provider_funds (" + COLUMNS + ") values (?, ?, ?, ?, ?, ?)",
        entry.id(),
        entry.providerKey(),
        entry.amountUsd(),
        entry.reason(),
        entry.createdBy(),
        Timestamp.from(entry.createdAt()));
  }

  /** {@inheritDoc} */
  @Override
  public void appendMovement(ProviderFundsEntry entry, UUID credentialId, FundsMovement movement) {
    jdbc.update(
        "insert into llm.ai_provider_funds (" + COLUMNS + ", credential_id, movement) values (?, ?, ?, ?, ?, ?, ?, ?)",
        entry.id(),
        entry.providerKey(),
        entry.amountUsd(),
        entry.reason(),
        entry.createdBy(),
        Timestamp.from(entry.createdAt()),
        credentialId,
        movement.name());
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, List<KeyFundsMovement>> movementsByCredential(Collection<UUID> credentialIds) {
    if (credentialIds.isEmpty()) {
      return Map.of();
    }
    UUID[] ids = credentialIds.toArray(UUID[]::new);
    Map<UUID, List<KeyFundsMovement>> movements = new LinkedHashMap<>();
    jdbc.query(
        connection -> {
          PreparedStatement statement = connection.prepareStatement(
              "select " + COLUMNS + ", credential_id, movement from llm.ai_provider_funds"
                  + " where credential_id = any(?) order by credential_id, seq");
          statement.setArray(1, connection.createArrayOf("uuid", ids));
          return statement;
        },
        rs -> {
          movements.computeIfAbsent(rs.getObject("credential_id", UUID.class), id -> new ArrayList<>())
              .add(new KeyFundsMovement(FundsMovement.valueOf(rs.getString("movement")), entry(rs)));
        });
    return movements;
  }

  /** Global and course keys of the request's organization (a course key without
   * its own column takes its course's owner) plus the personal keys, which the
   * caller still filters by owner. Without an organization only personal keys.
   * @return active keys, oldest first */
  @Override
  public List<FundedKey> keys() {
    return jdbc.query(
        "select c.id, c.provider_key, c.display_name, c.scope, c.course_cohort_id, c.owner_user_id"
            + " from llm.provider_credentials c"
            + " left join llm.course_organizations o on o.course_id = c.course_cohort_id"
            + " where c.state = 'ACTIVE'"
            + " and (c.scope = 'USER' or coalesce(c.organization_id, o.organization_id) = ?::uuid)"
            + " order by c.created_at, c.id",
        (rs, row) -> fundedKey(rs),
        organizations.optionalOrganizationFilter().orElse(null));
  }

  /** {@inheritDoc} */
  @Override
  public List<FundedKey> keys(String query, Collection<String> providerAliases) {
    String term = query == null ? "" : query.trim();
    String aliases = providerAliases.isEmpty() ? "" : " or c.provider_key in ("
        + String.join(",", java.util.Collections.nCopies(providerAliases.size(), "?")) + ")";
    List<Object> parameters = new ArrayList<>();
    parameters.add(organizations.optionalOrganizationFilter().orElse(null));
    parameters.add(term);
    parameters.add("%" + term + "%");
    parameters.add("%" + term + "%");
    parameters.addAll(providerAliases);
    return jdbc.query(
        "select c.id, c.provider_key, c.display_name, c.scope, c.course_cohort_id, c.owner_user_id"
            + " from llm.provider_credentials c"
            + " left join llm.course_organizations o on o.course_id = c.course_cohort_id"
            + " where c.state = 'ACTIVE' and c.scope in ('GLOBAL', 'COURSE')"
            + " and coalesce(c.organization_id, o.organization_id) = ?::uuid"
            + " and (? = '' or c.provider_key ilike ? or c.display_name ilike ?" + aliases + ")"
            + " order by c.provider_key, c.display_name, c.id",
        (rs, row) -> fundedKey(rs),
        parameters.toArray());
  }

  private static FundedKey fundedKey(ResultSet rs) throws SQLException {
    return new FundedKey(
        rs.getObject("id", UUID.class), rs.getString("provider_key"), rs.getString("display_name"),
        rs.getString("scope"), rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("owner_user_id", UUID.class));
  }

  private static ProviderFundsEntry entry(ResultSet rs) throws SQLException {
    return new ProviderFundsEntry(
        rs.getObject("id", UUID.class),
        rs.getString("provider_key"),
        rs.getBigDecimal("amount_usd"),
        rs.getString("reason"),
        rs.getObject("created_by", UUID.class),
        rs.getTimestamp("created_at").toInstant());
  }
}
