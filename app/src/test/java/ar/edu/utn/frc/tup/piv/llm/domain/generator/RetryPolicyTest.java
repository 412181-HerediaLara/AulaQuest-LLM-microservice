package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {

  private final RetryPolicy policy =
      new RetryPolicy(3, Duration.ofSeconds(30), Duration.ofMinutes(10));

  @Test
  void theWaitDoublesWithEachAttempt() {
    assertThat(policy.delayAfter(1)).isEqualTo(Duration.ofSeconds(30));
    assertThat(policy.delayAfter(2)).isEqualTo(Duration.ofSeconds(60));
    assertThat(policy.delayAfter(3)).isEqualTo(Duration.ofSeconds(120));
  }

  @Test
  void theWaitHasACeilingAndNeverGoesBelowTheBase() {
    assertThat(policy.delayAfter(0)).isEqualTo(Duration.ofSeconds(30));
    assertThat(policy.delayAfter(1_000)).isEqualTo(policy.delayAfter(17));
  }

  @Test
  void itIsExhaustedOnceTheMaximumAttemptsAreDone() {
    assertThat(policy.isExhausted(2)).isFalse();
    assertThat(policy.isExhausted(3)).isTrue();
    assertThat(policy.isExhausted(4)).isTrue();
  }

  @Test
  void invalidValuesAreRejected() {
    Duration ok = Duration.ofSeconds(1);
    assertThatThrownBy(() -> new RetryPolicy(0, ok, ok)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RetryPolicy(1, null, ok)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RetryPolicy(1, Duration.ZERO, ok))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RetryPolicy(1, ok, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RetryPolicy(1, ok, Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
