package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

  /** @param jdbcParam acceso JDBC */
  public AiProviderFundsRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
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
  public Map<String, ProviderFundsEntry> latestByProvider() {
    Map<String, ProviderFundsEntry> latest = new LinkedHashMap<>();
    jdbc.query(
        "select distinct on (provider_key) " + COLUMNS
            + " from llm.ai_provider_funds where credential_id is null order by provider_key, created_at desc",
        rs -> {
          ProviderFundsEntry entry = entry(rs);
          latest.put(entry.providerKey(), entry);
        });
    return latest;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ProviderFundsEntry> latest(String providerKey) {
    return jdbc
        .query(
            "select " + COLUMNS
                + " from llm.ai_provider_funds where provider_key = ? and credential_id is null"
                + " order by created_at desc limit 1",
            (rs, row) -> entry(rs),
            providerKey)
        .stream()
        .findFirst();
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
                  + " where credential_id = any(?) order by credential_id, created_at, seq");
          statement.setArray(1, connection.createArrayOf("uuid", ids));
          return statement;
        },
        rs -> {
          movements.computeIfAbsent(rs.getObject("credential_id", UUID.class), id -> new ArrayList<>())
              .add(new KeyFundsMovement(FundsMovement.valueOf(rs.getString("movement")), entry(rs)));
        });
    return movements;
  }

  /** {@inheritDoc} */
  @Override
  public List<FundedKey> keys() {
    return jdbc.query(
        "select id, provider_key, display_name, scope, course_cohort_id, owner_user_id"
            + " from llm.provider_credentials where state = 'ACTIVE' order by created_at, id",
        (rs, row) -> new FundedKey(
            rs.getObject("id", UUID.class), rs.getString("provider_key"), rs.getString("display_name"),
            rs.getString("scope"), rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("owner_user_id", UUID.class)));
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
