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
        + " where credential_id = ? and configuration_revision = ? and state = 'SUSPENDED'",
        (rs, index) -> rs.getObject(1, UUID.class), key.credentialId(), key.revision()).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void suspend(Key key) {
    jdbc.update("insert into llm.credential_economic_availability"
        + " (credential_id, configuration_revision, suspension_id, state, reason)"
        + " values (?, ?, ?, 'SUSPENDED', 'PROVIDER_ECONOMIC_QUOTA')"
        + " on conflict (credential_id, configuration_revision) do update set suspension_id = excluded.suspension_id,"
        + " state = 'SUSPENDED', observed_at = clock_timestamp(), reopened_at = null",
        key.credentialId(), key.revision(), UUID.randomUUID());
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean reopen(Key key, UUID expectedSuspension, CallerIdentity actor) {
    int changed = jdbc.update("update llm.credential_economic_availability set state = 'AVAILABLE',"
        + " reopened_at = clock_timestamp() where credential_id = ? and configuration_revision = ?"
        + " and suspension_id = ? and state = 'SUSPENDED'", key.credentialId(), key.revision(), expectedSuspension);
    if (changed > 0) {
      audit.record("gateway.credential.economic-reopened", "provider-credential", key.credentialId(), actor,
          "{\"revision\":\"" + key.revision() + "\",\"suspension_id\":\"" + expectedSuspension + "\"}");
    }
    return changed > 0;
  }
}
