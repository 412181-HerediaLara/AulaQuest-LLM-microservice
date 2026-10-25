package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Disponibilidad económica compartida entre instancias. */
@Repository
public class JdbcCredentialEconomicAvailability implements CredentialEconomicAvailabilityPort {
  /** Motivo del saldo agotado, que solo se reabre al rotar la key o con la prueba. */
  private static final String QUOTA = "PROVIDER_ECONOMIC_QUOTA";
  /** Una suspensión por fallas seguidas termina sola; la del saldo no. */
  private static final String STILL_SUSPENDED = " and (suspended_until is null or suspended_until > clock_timestamp())";
  /** Base exclusiva de LLM. */
  private final JdbcTemplate jdbc;
  /** La reapertura no se confirma sin auditoría. */
  private final AuditRecordPort audit;

  /** @param jdbcParam persistencia
   * @param auditParam auditoría */
  public JdbcCredentialEconomicAvailability(JdbcTemplate jdbcParam, AuditRecordPort auditParam) {
    jdbc = jdbcParam;
    audit = auditParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> suspension(Key key) {
    return jdbc.query("select suspension_id from llm.credential_economic_availability"
        + " where credential_id = ? and configuration_revision = ? and state = 'SUSPENDED'" + STILL_SUSPENDED,
        (rs, index) -> rs.getObject(1, UUID.class), key.credentialId(), key.revision()).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Suspension> current(Key key) {
    return jdbc.query("select suspension_id, reason, observed_at, suspended_until"
        + " from llm.credential_economic_availability"
        + " where credential_id = ? and configuration_revision = ? and state = 'SUSPENDED'" + STILL_SUSPENDED,
        (rs, index) -> new Suspension(rs.getObject("suspension_id", UUID.class), rs.getString("reason"),
            rs.getTimestamp("observed_at").toInstant(),
            rs.getTimestamp("suspended_until") == null ? null : rs.getTimestamp("suspended_until").toInstant()),
        key.credentialId(), key.revision()).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void suspend(Key key) {
    jdbc.update("insert into llm.credential_economic_availability"
        + " (credential_id, configuration_revision, suspension_id, state, reason)"
        + " values (?, ?, ?, 'SUSPENDED', 'PROVIDER_ECONOMIC_QUOTA')"
        + " on conflict (credential_id, configuration_revision) do update set suspension_id = excluded.suspension_id,"
        + " state = 'SUSPENDED', reason = excluded.reason, suspended_until = null, consecutive_failures = 0,"
        + " backoff_minutes = 0, observed_at = clock_timestamp(), reopened_at = null",
        key.credentialId(), key.revision(), UUID.randomUUID());
  }

  // La cuenta y la espera viven en la fila de la revisión; el lock serializa
  // dos réplicas que fallan a la vez.
  /** {@inheritDoc} */
  @Override
  @Transactional
  public void recordFailure(Key key, FailurePolicy policy) {
    var row = jdbc.query("select state, reason, consecutive_failures, backoff_minutes"
        + " from llm.credential_economic_availability where credential_id = ? and configuration_revision = ? for update",
        (rs, index) -> new Row(rs.getString("state"), rs.getString("reason"), rs.getInt("consecutive_failures"),
            rs.getInt("backoff_minutes")),
        key.credentialId(), key.revision()).stream().findFirst();
    if (row.isPresent() && "SUSPENDED".equals(row.get().state()) && QUOTA.equals(row.get().reason())) {
      return;
    }
    int failures = row.map(Row::failures).orElse(0) + 1;
    int previous = row.map(Row::backoff).orElse(0);
    boolean suspend = failures >= policy.threshold();
    int baseMinutes = (int) policy.base().toMinutes();
    int backoff = !suspend ? 0 : previous == 0 ? baseMinutes : (int) Math.min(policy.max().toMinutes(), previous * 2L);
    jdbc.update("insert into llm.credential_economic_availability (credential_id, configuration_revision, suspension_id,"
        + " state, reason, consecutive_failures, backoff_minutes, suspended_until)"
        + " values (?, ?, ?, ?, 'REPEATED_FAILURES', ?, ?, case when ? then clock_timestamp() + make_interval(mins => ?) end)"
        + " on conflict (credential_id, configuration_revision) do update set suspension_id = excluded.suspension_id,"
        + " state = excluded.state, reason = excluded.reason, consecutive_failures = excluded.consecutive_failures,"
        + " backoff_minutes = excluded.backoff_minutes, suspended_until = excluded.suspended_until,"
        + " observed_at = clock_timestamp(), reopened_at = null",
        key.credentialId(), key.revision(), UUID.randomUUID(), suspend ? "SUSPENDED" : "AVAILABLE", failures, backoff,
        suspend, backoff);
  }

  /** {@inheritDoc} */
  @Override
  public void recordSuccess(Key key) {
    jdbc.update("update llm.credential_economic_availability set consecutive_failures = 0, backoff_minutes = 0,"
        + " suspended_until = null, state = 'AVAILABLE' where credential_id = ? and configuration_revision = ?"
        + " and reason = 'REPEATED_FAILURES' and (consecutive_failures > 0 or state = 'SUSPENDED')",
        key.credentialId(), key.revision());
  }

  private record Row(String state, String reason, int failures, int backoff) { }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean reopen(Key key, UUID expectedSuspension, CallerIdentity actor) {
    int changed = jdbc.update("update llm.credential_economic_availability set state = 'AVAILABLE',"
        + " reopened_at = clock_timestamp(), consecutive_failures = 0, backoff_minutes = 0, suspended_until = null"
        + " where credential_id = ? and configuration_revision = ?"
        + " and suspension_id = ? and state = 'SUSPENDED'", key.credentialId(), key.revision(), expectedSuspension);
    if (changed > 0) {
      audit.record("gateway.credential.economic-reopened", "provider-credential", key.credentialId(), actor,
          "{\"revision\":\"" + key.revision() + "\",\"suspension_id\":\"" + expectedSuspension + "\"}");
    }
    return changed > 0;
  }
}
