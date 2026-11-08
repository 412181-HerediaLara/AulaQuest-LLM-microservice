package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcCredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort.FailurePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort.Key;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** D5 en la base: 3 fallas seguidas cortan la key, la espera se duplica hasta el máximo, un éxito o la prueba reinician. */
class PersonalKeySuspensionIT extends AbstractIntegrationIT {
  private static final UUID TEACHER = UUID.randomUUID();
  private static final FailurePolicy POLICY = new FailurePolicy(3, Duration.ofMinutes(10), Duration.ofMinutes(60));

  @Autowired private CredentialEconomicAvailabilityPort store;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void threeConsecutiveFailuresSuspendWithADoublingBackoffAndASuccessResetsTheCount() {
    var key = newKey();
    store.recordFailure(key, POLICY);
    store.recordFailure(key, POLICY);
    assertThat(store.suspension(key)).isEmpty();

    store.recordFailure(key, POLICY);
    var first = store.current(key).orElseThrow();
    assertThat(first.reason()).isEqualTo("REPEATED_FAILURES");
    assertThat(Duration.between(first.since(), first.until())).isBetween(Duration.ofMinutes(9), Duration.ofMinutes(11));
    assertThat(store.suspension(key)).contains(first.id());

    // La espera vence: la key vuelve a probarse; si falla de nuevo, la espera se duplica.
    expire(key);
    assertThat(store.suspension(key)).isEmpty();
    store.recordFailure(key, POLICY);
    assertThat(minutes(key)).isEqualTo(20);
    expire(key);
    store.recordFailure(key, POLICY);
    assertThat(minutes(key)).isEqualTo(40);
    expire(key);
    store.recordFailure(key, POLICY);
    store.recordFailure(key, POLICY);
    assertThat(minutes(key)).isEqualTo(60);

    store.recordSuccess(key);
    assertThat(store.suspension(key)).isEmpty();
    assertThat(jdbc.queryForObject("select consecutive_failures from llm.credential_economic_availability"
        + " where credential_id=?", Integer.class, key.credentialId())).isZero();
    store.recordFailure(key, POLICY);
    store.recordFailure(key, POLICY);
    assertThat(store.suspension(key)).isEmpty();
  }

  @Test
  void aFailureBeforeTheThresholdIsClearedBySuccessAndTheQuotaSuspensionIsNeverTouchedByCounts() {
    var key = newKey();
    store.recordFailure(key, POLICY);
    store.recordSuccess(key);
    store.recordFailure(key, POLICY);
    store.recordFailure(key, POLICY);
    assertThat(store.suspension(key)).isEmpty();

    var quota = newKey();
    store.suspend(quota);
    var suspension = store.current(quota).orElseThrow();
    assertThat(suspension.reason()).isEqualTo("PROVIDER_ECONOMIC_QUOTA");
    assertThat(suspension.until()).isNull();
    store.recordFailure(quota, POLICY);
    store.recordSuccess(quota);
    assertThat(store.suspension(quota)).contains(suspension.id());
  }

  @Test
  void theTeachersProbeReopensATemporarySuspensionAndRestartsTheCount() {
    var key = newKey();
    for (int i = 0; i < 3; i++) {
      store.recordFailure(key, POLICY);
    }
    var id = store.suspension(key).orElseThrow();
    var actor = CallerIdentity.ofUser(TEACHER, "synthetic-probe", "trace");
    var other = new JdbcCredentialEconomicAvailability(jdbc, new AuditRepository(jdbc));

    assertThat(other.reopen(key, id, actor)).isTrue();

    assertThat(store.suspension(key)).isEmpty();
    store.recordFailure(key, POLICY);
    assertThat(store.suspension(key)).isEmpty();
  }

  private Key newKey() {
    UUID credential = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials(organization_id, id,provider_key,display_name,secret_mask,created_by_user_id,"
        + " scope,secret_source,secret_ref,secret_version) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?,'openai-compatible','synthetic-' || gen_random_uuid(),'mask',?,'GLOBAL','VAULT','synthetic/only',1)",
        credential, TEACHER);
    return new Key(credential, "b".repeat(64));
  }

  private void expire(Key key) {
    jdbc.update("update llm.credential_economic_availability set suspended_until = clock_timestamp() - interval '1 second'"
        + " where credential_id=?", key.credentialId());
  }

  private int minutes(Key key) {
    var current = store.current(key).orElseThrow();
    return jdbc.queryForObject("select backoff_minutes from llm.credential_economic_availability where suspension_id=?",
        Integer.class, current.id());
  }
}
