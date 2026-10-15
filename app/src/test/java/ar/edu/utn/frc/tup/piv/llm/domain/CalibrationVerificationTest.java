package ar.edu.utn.frc.tup.piv.llm.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationVerificationTest {

  private static final Instant REQUESTED_AT = Instant.parse("2026-10-07T12:00:00Z");

  @Test
  void supportsEveryDefinedStateTransitionWithoutMutatingTheOriginal() {
    var queued = verification(CalibrationVerification.Status.QUEUED);
    var running = queued.transitionTo(CalibrationVerification.Status.RUNNING);

    assertThat(running.state()).isEqualTo(CalibrationVerification.Status.RUNNING);
    assertThat(queued.state()).isEqualTo(CalibrationVerification.Status.QUEUED);
    assertThat(running.transitionTo(CalibrationVerification.Status.PASSED).state())
        .isEqualTo(CalibrationVerification.Status.PASSED);
    assertThat(running.transitionTo(CalibrationVerification.Status.FAILED_TOLERANCE).state())
        .isEqualTo(CalibrationVerification.Status.FAILED_TOLERANCE);
    assertThat(running.transitionTo(CalibrationVerification.Status.FAILED_OPERATIONAL).state())
        .isEqualTo(CalibrationVerification.Status.FAILED_OPERATIONAL);
    assertThat(running.transitionTo(CalibrationVerification.Status.CANCELLED).state())
        .isEqualTo(CalibrationVerification.Status.CANCELLED);
    assertThat(queued.transitionTo(CalibrationVerification.Status.CANCELLED).state())
        .isEqualTo(CalibrationVerification.Status.CANCELLED);
  }

  @Test
  void rejectsTransitionsOutOfTerminalStatesAndIllegalShortcuts() {
    var queued = verification(CalibrationVerification.Status.QUEUED);
    var passed = verification(CalibrationVerification.Status.RUNNING)
        .transitionTo(CalibrationVerification.Status.PASSED);

    assertThatThrownBy(() -> queued.transitionTo(CalibrationVerification.Status.PASSED))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> passed.transitionTo(CalibrationVerification.Status.RUNNING))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void requiresReasonForManualWindows() {
    assertThatThrownBy(() -> new CalibrationVerification(
        new CalibrationVerification.Identity(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, "key"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.MANUAL, null, "  "),
        CalibrationVerification.Status.QUEUED, REQUESTED_AT))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static CalibrationVerification verification(CalibrationVerification.Status status) {
    return new CalibrationVerification(
        new CalibrationVerification.Identity(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, "window-2026-10"),
        new CalibrationVerification.RequestOrigin(CalibrationVerification.Origin.SCHEDULED, null, null),
        status, REQUESTED_AT);
  }
}
