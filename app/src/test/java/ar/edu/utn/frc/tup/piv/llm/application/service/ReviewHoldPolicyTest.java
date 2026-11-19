package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El hold sale del plazo real de Motor de la organización menos un margen, y sin cierre no se retiene. */
class ReviewHoldPolicyTest {
  private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");
  private static final UUID SHORT_ORG = UUID.randomUUID();
  private static final UUID LONG_ORG = UUID.randomUUID();
  private static final UUID OTHER_ORG = UUID.randomUUID();

  private final ReviewHoldPolicy policy = new ReviewHoldPolicy(Duration.ofHours(20), Duration.ofHours(1),
      Duration.ofHours(1), Duration.ofHours(24), SHORT_ORG + "=PT12H, " + LONG_ORG + "=PT72H");

  @Test
  void anOrganizationWithoutItsOwnDeadlineUsesTheDefaultAndTheCapOf20Hours() {
    assertThat(policy.motorDeadlineOf(OTHER_ORG)).isEqualTo(Duration.ofHours(24));
    assertThat(policy.holdOf(OTHER_ORG)).isEqualTo(Duration.ofHours(20));
  }

  @Test
  void aShorterMotorDeadlineShortensTheHoldByTheMargin() {
    assertThat(policy.motorDeadlineOf(SHORT_ORG)).isEqualTo(Duration.ofHours(12));
    assertThat(policy.holdOf(SHORT_ORG)).isEqualTo(Duration.ofHours(11));
  }

  @Test
  void aLongerMotorDeadlineNeverExceedsTheCap() {
    assertThat(policy.holdOf(LONG_ORG)).isEqualTo(Duration.ofHours(20));
  }

  @Test
  void theDueDateCountsFromTheCloseOfTheAttemptInMicroseconds() {
    Instant closed = NOW.minus(Duration.ofHours(2)).plusNanos(123_456_789);

    assertThat(policy.dueAt(SHORT_ORG, closed, NOW))
        .contains(closed.plus(Duration.ofHours(11)).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
  }

  @Test
  void withoutTheCloseOfTheAttemptNothingIsHeld() {
    assertThat(policy.dueAt(OTHER_ORG, null, NOW)).isEmpty();
  }

  @Test
  void withLessThanTheMinimumWindowLeftNothingIsHeld() {
    Instant closedFor19h30 = NOW.minus(Duration.ofHours(19)).minus(Duration.ofMinutes(30));
    Instant closedFor19h = NOW.minus(Duration.ofHours(19));
    Instant closedFor18h59 = NOW.minus(Duration.ofHours(18)).minus(Duration.ofMinutes(59));

    assertThat(policy.dueAt(OTHER_ORG, closedFor19h30, NOW)).isEmpty();
    assertThat(policy.dueAt(OTHER_ORG, closedFor19h, NOW)).as("queda exactamente la ventana").isEmpty();
    assertThat(policy.dueAt(OTHER_ORG, closedFor18h59, NOW)).isPresent();
  }

  @Test
  void aMotorDeadlineNoLongerThanTheMarginNeverHolds() {
    var tight = new ReviewHoldPolicy(Duration.ofHours(20), Duration.ofHours(1), Duration.ZERO, Duration.ofHours(1), "");

    assertThat(tight.holdOf(OTHER_ORG)).isZero();
    assertThat(tight.dueAt(OTHER_ORG, NOW, NOW)).isEmpty();
  }

  @Test
  void anEmptyOrNullListOfDeadlinesMeansTheDefaultForEveryone() {
    var empty = new ReviewHoldPolicy(Duration.ofHours(20), Duration.ofHours(1), Duration.ofHours(1),
        Duration.ofHours(24), null);

    assertThat(empty.motorDeadlineOf(SHORT_ORG)).isEqualTo(Duration.ofHours(24));
  }

  @Test
  void invalidConfigurationFailsAtStartup() {
    Duration h = Duration.ofHours(1);
    assertThatThrownBy(() -> new ReviewHoldPolicy(Duration.ZERO, h, h, h, "")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReviewHoldPolicy(h, h.negated(), h, h, "")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReviewHoldPolicy(h, h, h.negated(), h, "")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReviewHoldPolicy(h, h, h, Duration.ZERO, "")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReviewHoldPolicy(h, h, h, h, "sin-igual")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReviewHoldPolicy(h, h, h, h, "no-uuid=PT1H")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReviewHoldPolicy(h, h, h, h, SHORT_ORG + "=PT0S")).isInstanceOf(IllegalArgumentException.class);
  }
}
