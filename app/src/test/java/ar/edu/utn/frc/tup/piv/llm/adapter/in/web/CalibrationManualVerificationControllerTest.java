package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationVerificationAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.ManualVerificationRequestService;
import ar.edu.utn.frc.tup.piv.llm.application.service.VerificationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class CalibrationManualVerificationControllerTest {
  private final CalibrationVerificationAuthorization authorization =
      mock(CalibrationVerificationAuthorization.class);
  private final VerificationRepository verifications = mock(VerificationRepository.class);
  private final ManualVerificationRequestService requests =
      mock(ManualVerificationRequestService.class);
  private final CalibrationManualVerificationController controller =
      new CalibrationManualVerificationController(authorization, verifications, requests);

  @Test
  void queuesManualVerificationForAuthorizedActiveRun() {
    UUID activation = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    UUID actorId = UUID.randomUUID();
    var caller = new CallerIdentity("gateway", actorId, "request", null);
    var window = new CalibrationVerification(new CalibrationVerification.Identity(
        UUID.randomUUID(), course, activation, UUID.randomUUID(), "MANUAL_" + key),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL,
            actorId, "review"), CalibrationVerification.Status.QUEUED, Instant.now());
    when(verifications.findActiveCourseForActivation(activation)).thenReturn(Optional.of(course));
    when(authorization.requireCourseMutation(course)).thenReturn(caller);
    when(verifications.findWindow(activation, "MANUAL_" + key)).thenReturn(Optional.empty());
    when(requests.requestForActivation(
        org.mockito.ArgumentMatchers.any(ManualVerificationRequestService.ManualRequest.class),
        org.mockito.ArgumentMatchers.eq(activation))).thenReturn(window);

    var response = controller.verify(activation,
        new CalibrationVerificationDtos.TriggerManualVerificationRequest(" review "), key,
        "request-id", "00-trace");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().id()).isEqualTo(window.verificationId());
    assertThat(response.getBody().state()).isEqualTo("QUEUED");
    verify(authorization).requireCourseMutation(course);
    verify(requests).requestForActivation(
        org.mockito.ArgumentMatchers.any(ManualVerificationRequestService.ManualRequest.class),
        org.mockito.ArgumentMatchers.eq(activation));
  }

  @Test
  void replaysExistingManualWindowWithoutCreatingAnother() {
    UUID activation = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    UUID actorId = UUID.randomUUID();
    var caller = new CallerIdentity("gateway", actorId, "request", null);
    var window = new CalibrationVerification(new CalibrationVerification.Identity(
        UUID.randomUUID(), course, activation, UUID.randomUUID(), "MANUAL_" + key),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL,
            actorId, "review"), CalibrationVerification.Status.QUEUED, Instant.now());
    when(verifications.findActiveCourseForActivation(activation)).thenReturn(Optional.of(course));
    when(authorization.requireCourseMutation(course)).thenReturn(caller);
    when(verifications.findWindow(activation, "MANUAL_" + key)).thenReturn(Optional.of(window));

    var response = controller.verify(activation,
        new CalibrationVerificationDtos.TriggerManualVerificationRequest("review"), key,
        "request-id", null);

    assertThat(response.getBody().id()).isEqualTo(window.verificationId());
  }

  @Test
  void readOnlyProfessorCannotVerify() {
    UUID activation = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    when(verifications.findActiveCourseForActivation(activation)).thenReturn(Optional.of(course));
    when(authorization.requireCourseMutation(course))
        .thenThrow(new org.springframework.web.server.ResponseStatusException(
            HttpStatus.FORBIDDEN, "El actor no tiene permisos de escritura en este curso"));

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
        controller.verify(activation,
            new CalibrationVerificationDtos.TriggerManualVerificationRequest("review"), UUID.randomUUID(),
            "request-id", null))
        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
        .hasMessageContaining("El actor no tiene permisos de escritura en este curso");
  }
}
