package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class PracticalInferenceLimitsTest {
  private final PracticalInferenceLimits limits = new PracticalInferenceLimits(16_384, Duration.ofMinutes(4));

  @Test
  void aRequestedOutputCapAboveTheCapIsClamped() {
    assertThat(limits.outputTokens(null)).isEqualTo(16_384);
    assertThat(limits.outputTokens(20_000)).isEqualTo(16_384);
    assertThat(limits.outputTokens(100)).isEqualTo(100);
  }

  @Test
  void aTimeoutAboveTheMaximumIsClampedNotRejected() {
    assertThat(limits.timeout(600_000L)).isEqualTo(Duration.ofMillis(240_000));
    assertThat(limits.timeout(null)).isEqualTo(Duration.ofMinutes(4));
  }

  @Test
  void nonPositiveLimitsAreRejected() {
    assertThatThrownBy(() -> new PracticalInferenceLimits(0, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
