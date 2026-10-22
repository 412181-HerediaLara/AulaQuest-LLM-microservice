package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.VerificationPolicy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class VerificationPolicyServiceTest {
  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
  private final CapturingRepository repository = new CapturingRepository();
  private final VerificationPolicyService service = new VerificationPolicyService(repository,
      Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void enableSchedulesFromInjectedClockAndAudits() {
    UUID cohort = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    var policy = service.enable(cohort, actor, Duration.ofMinutes(10),
        new VerificationPolicyService.RequestContext("req-1", "trace-1"));

    assertThat(policy.nextDueAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    assertThat(repository.audit).isEqualTo(new VerificationRepository.PolicyAudit(cohort, actor,
        new VerificationRepository.PolicyAction("POLICY_ENABLED", false, true, null),
        new VerificationRepository.AuditContext("req-1", "trace-1"), NOW));
  }

  @Test
  void disableRequiresReasonAndAuditsValidReason() {
    UUID cohort = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    var existing = new VerificationPolicy(cohort, true, Duration.ofMinutes(10), NOW, null);
    repository.policy = Optional.of(existing);

    var context = new VerificationPolicyService.RequestContext("req-2", "trace-2");
    assertThatThrownBy(() -> service.disable(cohort, actor, "  ", context))
        .isInstanceOfSatisfying(VerificationPolicyService.VerificationPolicyException.class,
        error -> assertCoded(error, "VERIFICATION_DISABLE_REASON_REQUIRED", HttpStatus.BAD_REQUEST));
    var disabled = service.disable(cohort, actor, "operational pause", context);

    assertThat(disabled.enabled()).isFalse();
    assertThat(repository.audit).isEqualTo(new VerificationRepository.PolicyAudit(cohort, actor,
        new VerificationRepository.PolicyAction("POLICY_DISABLED", true, false, "operational pause"),
        new VerificationRepository.AuditContext("req-2", "trace-2"), NOW));
  }

  @Test
  void updatePolicyComposesStateAndIntervalChanges() {
    UUID cohort = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    repository.policy = Optional.of(new VerificationPolicy(cohort, true,
        Duration.ofMinutes(10), NOW, null));
    var updated = service.updatePolicy(new VerificationPolicyService.PolicyUpdate(cohort, false,
        Duration.ofMinutes(20).toSeconds(), "pausa operativa",
        new VerificationPolicyService.PolicyActorContext(actor,
            new VerificationPolicyService.RequestContext("req-update", "trace-update"))));

    assertThat(updated.policy().enabled()).isFalse();
    assertThat(updated.policy().interval()).isEqualTo(Duration.ofMinutes(20));
    assertThat(repository.audit.action().reason()).isEqualTo("pausa operativa");
    assertThat(repository.audit.context().requestId()).isEqualTo("req-update");
  }

  @Test
  void updatePolicyRejectsDisablingWithoutReason() {
    assertThatThrownBy(() -> service.updatePolicy(new VerificationPolicyService.PolicyUpdate(
        UUID.randomUUID(), false, 3600, " ",
        new VerificationPolicyService.PolicyActorContext(UUID.randomUUID(),
            new VerificationPolicyService.RequestContext("req", null)))))
        .isInstanceOfSatisfying(VerificationPolicyService.VerificationPolicyException.class,
        error -> assertCoded(error, "VERIFICATION_DISABLE_REASON_REQUIRED", HttpStatus.BAD_REQUEST));
  }

  @Test
  void getPolicyReturnsNotFoundWhenNoPolicyExists() {
    assertThatThrownBy(() -> service.getPolicy(UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "VERIFICATION_NOT_FOUND", HttpStatus.NOT_FOUND));
  }

  @Test
  void disableAndChangeIntervalKeepTheLegacyConflictWhenThePolicyIsMissing() {
    UUID cohort = UUID.randomUUID();
    var context = new VerificationPolicyService.RequestContext("req", null);

    assertThatThrownBy(() -> service.disable(cohort, UUID.randomUUID(), "pause", context))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertCoded(error, "VERIFICATION_NOT_FOUND", HttpStatus.CONFLICT);
          assertThat(error.params()).containsEntry("courseCohortId", cohort);
        });
    assertThatThrownBy(() -> service.changeInterval(cohort, UUID.randomUUID(), Duration.ofMinutes(5)))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "VERIFICATION_NOT_FOUND", HttpStatus.CONFLICT));
  }

  private static void assertCoded(CodedException error, String code, HttpStatus status) {
    assertThat(error.code()).isEqualTo(code);
    assertThat(LlmErrorCode.statusOf(error)).isEqualTo(status);
  }

  private static final class CapturingRepository implements VerificationRepository {
    private Optional<VerificationPolicy> policy = Optional.empty();
    private VerificationRepository.PolicyAudit audit;

    @Override public Optional<VerificationPolicy> findPolicy(UUID cohortId) { return policy; }
    @Override public VerificationPolicy savePolicy(VerificationPolicy value) { policy = Optional.of(value); return value; }
    @Override public VerificationPolicy savePolicy(VerificationPolicy value, UUID actorId) { return savePolicy(value); }
    @Override public Optional<ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification> findWindow(UUID activationId, String windowKey) { return Optional.empty(); }
    @Override public Optional<ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification> findVerification(UUID verificationId) { return Optional.empty(); }
    @Override public java.util.List<ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification> findWindows(UUID cohortId) { return java.util.List.of(); }
    @Override public ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification saveWindow(ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification value) { return value; }
    @Override public Optional<ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification> claimNext(String owner, Instant now, Duration lease) { return Optional.empty(); }
    @Override public int scheduleDuePolicies(Instant now) { return 0; }
    @Override public void complete(ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification value, VerificationRepository.VerificationResult result, Instant finishedAt, Instant retryAt, String errorCode) { }
    @Override public void auditPolicy(VerificationRepository.PolicyAudit value) { audit = value; }
  }
}
