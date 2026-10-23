package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ManualVerificationRequestServiceTest {
  private static final Instant NOW = Instant.parse("2026-10-07T12:00:00Z");
  private final VerificationRepository repository = mock(VerificationRepository.class);
  private final ManualVerificationRequestService service = new ManualVerificationRequestService(
      repository, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void createsAndAuditsManualWindowAgainstActiveCalibration() {
    UUID course = UUID.randomUUID();
    UUID activation = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    UUID idempotency = UUID.randomUUID();
    when(repository.findActiveActivation(course))
        .thenReturn(Optional.of(new VerificationRepository.ActiveActivation(activation, deployment)));
    when(repository.saveWindow(any())).thenAnswer(invocation -> invocation.getArgument(0));

    var result = service.request(new ManualVerificationRequestService.ManualRequest(course, actor,
        idempotency, "reason", new VerificationPolicyService.RequestContext("req-1", "trace-1")));

    assertThat(result.activationId()).isEqualTo(activation);
    assertThat(result.deploymentId()).isEqualTo(deployment);
    assertThat(result.origin()).isEqualTo(CalibrationVerification.Origin.MANUAL);
    assertThat(result.windowKey()).isEqualTo("MANUAL_" + idempotency);
    assertThat(result.requestedAt()).isEqualTo(NOW);
    verify(repository).auditPolicy(new VerificationRepository.PolicyAudit(course, actor,
        new VerificationRepository.PolicyAction("MANUAL_REQUESTED", false, true, "reason"),
        new VerificationRepository.AuditContext("req-1", "trace-1"), NOW));
  }

  @Test
  void reportsAnExistingWindowAsConflict() {
    UUID course = UUID.randomUUID();
    UUID activation = UUID.randomUUID();
    when(repository.findActiveActivation(course)).thenReturn(Optional.of(
        new VerificationRepository.ActiveActivation(activation, UUID.randomUUID())));
    when(repository.saveWindow(any())).thenAnswer(invocation -> {
      CalibrationVerification attempted = invocation.getArgument(0);
      return new CalibrationVerification(new CalibrationVerification.Identity(UUID.randomUUID(),
          attempted.courseCohortId(), attempted.activationId(), attempted.deploymentId(),
          attempted.windowKey()), attempted.request(), attempted.state(), attempted.requestedAt());
    });

    assertThatThrownBy(() -> service.request(new ManualVerificationRequestService.ManualRequest(
        course, UUID.randomUUID(), UUID.randomUUID(), "reason",
        new VerificationPolicyService.RequestContext("req", null))))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "VERIFICATION_ALREADY_OPEN", HttpStatus.CONFLICT));
  }

  @Test
  void rejectsManualRequestWhenThereIsNoActiveCalibration() {
    when(repository.findActiveActivation(any())).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.request(new ManualVerificationRequestService.ManualRequest(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "reason",
        new VerificationPolicyService.RequestContext("req", null))))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "CALIBRATED_PROVIDER_UNAVAILABLE", HttpStatus.CONFLICT));
  }

  @Test
  void rejectsABlankReasonWithTheCourseAsParam() {
    UUID course = UUID.randomUUID();

    assertThatThrownBy(() -> service.request(new ManualVerificationRequestService.ManualRequest(
        course, UUID.randomUUID(), UUID.randomUUID(), "  ",
        new VerificationPolicyService.RequestContext("req", null))))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertCoded(error, "MANUAL_VERIFICATION_REASON_REQUIRED", HttpStatus.BAD_REQUEST);
          assertThat(error.params()).containsEntry("courseCohortId", course);
        });
  }

  @Test
  void rejectsAnActivationThatIsNoLongerTheActiveOne() {
    UUID course = UUID.randomUUID();
    UUID expected = UUID.randomUUID();
    when(repository.findActiveActivation(course)).thenReturn(Optional.of(
        new VerificationRepository.ActiveActivation(UUID.randomUUID(), UUID.randomUUID())));

    assertThatThrownBy(() -> service.requestForActivation(
        new ManualVerificationRequestService.ManualRequest(course, UUID.randomUUID(),
            UUID.randomUUID(), "reason", new VerificationPolicyService.RequestContext("req", null)),
        expected))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertCoded(error, "CALIBRATION_ACTIVATION_NOT_ACTIVE", HttpStatus.CONFLICT);
          assertThat(error.params()).containsEntry("activationId", expected);
        });
  }

  private static void assertCoded(CodedException error, String code, HttpStatus status) {
    assertThat(error.code()).isEqualTo(code);
    assertThat(LlmErrorCode.statusOf(error)).isEqualTo(status);
  }
}
