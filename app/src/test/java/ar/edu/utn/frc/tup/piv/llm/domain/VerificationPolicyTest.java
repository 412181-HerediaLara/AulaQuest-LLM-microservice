package ar.edu.utn.frc.tup.piv.llm.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VerificationPolicyTest {

  private static final Instant NOW = Instant.parse("2026-10-07T12:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  @Test
  void triggersOnlyWhenEnabledAndDue() {
    var due = policy(true, NOW);
    var future = policy(true, NOW.plusSeconds(1));
    var disabled = policy(false, NOW.minusSeconds(1));

    assertThat(due.isOverdue(CLOCK)).isTrue();
    assertThat(due.shouldTrigger(CLOCK)).isTrue();
    assertThat(future.isOverdue(CLOCK)).isFalse();
    assertThat(future.shouldTrigger(CLOCK)).isFalse();
    assertThat(disabled.isOverdue(CLOCK)).isTrue();
    assertThat(disabled.shouldTrigger(CLOCK)).isFalse();
  }

  @Test
  void missingDueDateDoesNotScheduleAnUnrecordedWindow() {
    var policy = new VerificationPolicy(UUID.randomUUID(), true, Duration.ofHours(1), null, null);

    assertThat(policy.isOverdue(CLOCK)).isFalse();
    assertThat(policy.shouldTrigger(CLOCK)).isFalse();
  }

  @Test
  void enforcesDatabaseIntervalBounds() {
    assertThatThrownBy(() -> policy(true, NOW, Duration.ofSeconds(59)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> policy(true, NOW, Duration.ofSeconds(31_536_001)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void missingCalibrationMetadataRemainsPendingAndCannotAutoActivate() {
    CalibrationValidity validity = CalibrationValidity.fromMetadata(Optional.empty());

    assertThat(validity).isEqualTo(CalibrationValidity.VERIFICATION_PENDING);
    assertThat(validity).isNotEqualTo(CalibrationValidity.RECALIBRATION_REQUIRED);
    assertThat(validity.permitsAutomaticActivation()).isFalse();
  }

  private static VerificationPolicy policy(boolean enabled, Instant dueAt) {
    return policy(enabled, dueAt, Duration.ofHours(24));
  }

  private static VerificationPolicy policy(boolean enabled, Instant dueAt, Duration interval) {
    return new VerificationPolicy(UUID.randomUUID(), enabled, interval, dueAt, null);
  }
}
