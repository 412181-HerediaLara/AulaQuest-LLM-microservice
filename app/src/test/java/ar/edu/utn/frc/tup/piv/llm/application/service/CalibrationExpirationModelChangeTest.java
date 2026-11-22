package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Suspension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationExpirationPort;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** V2: la suspensión por cambio de identidad del modelo. */
class CalibrationExpirationModelChangeTest {
  private final CalibrationExpirationPort expirations = mock(CalibrationExpirationPort.class);
  private final CalibrationActivationEventPort events = mock(CalibrationActivationEventPort.class);
  private final CalibrationExpirationService service =
      new CalibrationExpirationService(expirations, events, new CorrelationFactory());
  private final UUID runId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();

  @Test
  void suspendsTheActiveCourseCalibrationAndPublishesTheSuspensionWithTheNewReason() {
    UUID activationId = UUID.randomUUID();
    when(expirations.isPassed(runId)).thenReturn(true);
    when(expirations.challengeRun(runId)).thenReturn(Optional.empty());
    when(expirations.activeCourse(runId)).thenReturn(courseId);
    when(expirations.stage(runId)).thenReturn(Optional.of("COURSE"));
    when(expirations.activeActivation(courseId, runId)).thenReturn(activationId);

    assertThat(service.suspendForModelChange(runId)).isTrue();

    verify(expirations).expire(runId, "MODEL_IDENTITY_CHANGED");
    var event = ArgumentCaptor.forClass(Suspension.class);
    verify(events).suspended(event.capture(), any());
    assertThat(event.getValue().reasonCode()).isEqualTo("MODEL_IDENTITY_CHANGED");
    assertThat(event.getValue().activationId()).isEqualTo(activationId);
    assertThat(event.getValue().courseId()).isEqualTo(courseId);
    assertThat(event.getValue().scope()).isEqualTo("COURSE");
    assertThat(event.getValue().challengeId()).isNull();
  }

  @Test
  void suspendsAChallengeOwnCalibrationCarryingTheChallengeAndFreeingItsSlot() {
    UUID challengeId = UUID.randomUUID();
    when(expirations.isPassed(runId)).thenReturn(true);
    when(expirations.challengeRun(runId))
        .thenReturn(Optional.of(new CalibrationExpirationPort.ChallengeRun(courseId, challengeId)));
    when(expirations.stage(runId)).thenReturn(Optional.of("COURSE"));

    assertThat(service.suspendForModelChange(runId)).isTrue();

    verify(expirations).expire(runId, "MODEL_IDENTITY_CHANGED");
    verify(expirations).releaseChallengeSlot(runId);
    var event = ArgumentCaptor.forClass(Suspension.class);
    verify(events).suspended(event.capture(), any());
    assertThat(event.getValue().activationId()).isEqualTo(runId);
    assertThat(event.getValue().challengeId()).isEqualTo(challengeId);
    assertThat(event.getValue().courseId()).isEqualTo(courseId);
    assertThat(event.getValue().reasonCode()).isEqualTo("MODEL_IDENTITY_CHANGED");
  }

  @Test
  void theEventIdOfAChallengeSuspensionIsDeterministicSoARetryCollidesInTheOutbox() {
    when(expirations.isPassed(runId)).thenReturn(true);
    when(expirations.challengeRun(runId)).thenReturn(
        Optional.of(new CalibrationExpirationPort.ChallengeRun(courseId, UUID.randomUUID())));
    when(expirations.stage(runId)).thenReturn(Optional.of("COURSE"));

    service.suspendForModelChange(runId);
    service.suspendForModelChange(runId);

    var event = ArgumentCaptor.forClass(Suspension.class);
    verify(events, org.mockito.Mockito.times(2)).suspended(event.capture(), any());
    assertThat(event.getAllValues().get(0).eventId()).isEqualTo(event.getAllValues().get(1).eventId());
  }

  @Test
  void doesNothingWhenTheRunIsNoLongerGoverning() {
    when(expirations.isPassed(runId)).thenReturn(false);

    assertThat(service.suspendForModelChange(runId)).isFalse();

    verify(expirations, never()).expire(any(), any());
    verify(events, never()).suspended(any(), any());
  }
}
