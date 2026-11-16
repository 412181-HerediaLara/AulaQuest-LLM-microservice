package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiCallLogRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

/** AC-14 y AC-18: el alcance de la credencial se captura al invocar y el motivo de ruteo se persiste. */
@Transactional
class AiCallLogScopeSnapshotIT extends AbstractIntegrationIT {
  private static final String PROVIDER = "scope-snapshot";

  @Autowired private AiCallLogRepository callLog;

  private final UUID course = UUID.randomUUID();

  @BeforeEach
  void clean() {
    ownCourse(course);
    purgeCallLog("provider = ?", PROVIDER);
  }

  private AiCallEntry entry(UUID credentialId, String scope, String routingReason) {
    return new AiCallEntry(
        Instant.now(),
        new AiCallEntry.Call(ModelFunction.TUTOR, PROVIDER, "m1", credentialId, TestOrganization.ID, scope, null),
        new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID(), routingReason),
        true,
        new AiCallEntry.Measure(10, 10, new BigDecimal("3.00"), 5, "OK", 1),
        AiCallEntry.Trace.NONE);
  }

  private Map<String, Object> only() {
    return jdbc.queryForMap("select credential_scope::text as scope, routing_reason from llm.ai_call_log"
        + " where provider = ?", PROVIDER);
  }

  @Test
  void studentCallKeepsItsScopeWhenTheKeyIsGoneAndStaysOutOfThePlatformCaps() {
    UUID deletedKey = UUID.randomUUID();
    // Otros ITs de la misma base dejan llamadas de la plataforma: se compara contra lo previo.
    double before = platformUsage();
    callLog.save(entry(deletedKey, "STUDENT", "STUDENT"));

    assertThat(only()).containsEntry("scope", "STUDENT").containsEntry("routing_reason", "STUDENT");
    assertThat(platformUsage()).isEqualTo(before);
  }

  private double platformUsage() {
    return callLog.successfulUsageSince(Instant.now().minusSeconds(3600)).stream()
        .filter(day -> TestOrganization.ID.equals(day.organizationId()))
        .mapToDouble(day -> day.costUsd().doubleValue()).sum();
  }

  @Test
  void fallbackCallRecordsTheSystemScopeAndTheFallbackReason() {
    callLog.save(entry(null, null, "STUDENT_FALLBACK"));

    assertThat(only()).containsEntry("routing_reason", "STUDENT_FALLBACK");
    assertThat(only().get("scope")).isNull();
  }

  @Test
  void withoutReasonTheColumnStaysNull() {
    callLog.save(entry(null, null, null));

    assertThat(only().get("routing_reason")).isNull();
    assertThat(new AiCallAttribution(AiCallDomain.TUTOR, course, null).routingReason()).isNull();
  }

  @Test
  void aValueOutsideTheFiveReasonsIsRejected() {
    assertThatThrownBy(() -> callLog.save(entry(null, null, "OTHER")))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void theScopeCapturedAtInvocationIsVisibleOnlyInsideTheScope() {
    assertThat(AiCallScope.credentialScope()).isNull();
    String seen = AiCallScope.withCredentialScope("STUDENT", AiCallScope::credentialScope);
    assertThat(seen).isEqualTo("STUDENT");
    assertThat(AiCallScope.credentialScope()).isNull();
  }
}
