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

/** Fondos por proveedor ({@code llm.ai_provider_funds}), append-only. Cada carga
 * queda con la organización de la llamada y solo ella la ve. */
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
        "insert into llm.ai_provider_funds (" + COLUMNS + ", organization_id) values (?, ?, ?, ?, ?, ?, ?)",
        entry.id(),
        entry.providerKey(),
        entry.amountUsd(),
        entry.reason(),
        entry.createdBy(),
        Timestamp.from(entry.createdAt()),
        organizations.organizationForWrite());
  }

  /** {@inheritDoc} */
  @Override
  public void appendMovement(ProviderFundsEntry entry, UUID credentialId, FundsMovement movement) {
    jdbc.update(
        "insert into llm.ai_provider_funds (" + COLUMNS + ", credential_id, movement, organization_id)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        entry.id(),
        entry.providerKey(),
        entry.amountUsd(),
        entry.reason(),
        entry.createdBy(),
        Timestamp.from(entry.createdAt()),
        credentialId,
        movement.name(),
        organizations.organizationForWrite());
  }

  /** {@inheritDoc} */
  @Override
  public Map<UUID, List<KeyFundsMovement>> movementsByCredential(Collection<UUID> credentialIds) {
    if (credentialIds.isEmpty()) {
      return Map.of();
    }
    UUID[] ids = credentialIds.toArray(UUID[]::new);
    UUID organization = organizations.organizationFilter();
    Map<UUID, List<KeyFundsMovement>> movements = new LinkedHashMap<>();
    jdbc.query(
        connection -> {
          PreparedStatement statement = connection.prepareStatement(
              "select " + COLUMNS + ", credential_id, movement from llm.ai_provider_funds"
                  + " where credential_id = any(?) and organization_id = ? order by credential_id, seq");
          statement.setArray(1, connection.createArrayOf("uuid", ids));
          statement.setObject(2, organization);
          return statement;
        },
        rs -> {
          movements.computeIfAbsent(rs.getObject("credential_id", UUID.class), id -> new ArrayList<>())
              .add(new KeyFundsMovement(FundsMovement.valueOf(rs.getString("movement")), entry(rs)));
        });
    return movements;
  }

  /** Global and course keys of the request's organization plus the personal
   * keys, which the caller still filters by owner. Without an organization only
   * personal keys.
   * @return active keys, oldest first */
  @Override
  public List<FundedKey> keys() {
    return jdbc.query(
        "select c.id, c.provider_key, c.display_name, c.scope, c.course_cohort_id, c.owner_user_id"
            + " from llm.provider_credentials c"
            + " where c.state = 'ACTIVE'"
            + " and (c.scope = 'USER' or c.organization_id = ?::uuid)"
            + " order by c.created_at, c.id",
        (rs, row) -> new FundedKey(
            rs.getObject("id", UUID.class), rs.getString("provider_key"), rs.getString("display_name"),
            rs.getString("scope"), rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("owner_user_id", UUID.class)),
        organizations.optionalOrganizationFilter().orElse(null));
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
