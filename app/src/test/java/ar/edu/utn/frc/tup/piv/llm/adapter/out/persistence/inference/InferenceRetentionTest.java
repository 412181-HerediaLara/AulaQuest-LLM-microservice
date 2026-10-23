package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.inference;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class InferenceRetentionTest {

  @Test
  void everyRetentionPeriodMustBePositive() {
    assertThatThrownBy(() -> new InferenceRetention(null, Duration.ofDays(1), Duration.ofMinutes(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceRetention(Duration.ZERO, Duration.ofDays(1), Duration.ofMinutes(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceRetention(Duration.ofDays(1), Duration.ZERO, Duration.ofMinutes(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceRetention(Duration.ofDays(1), Duration.ofDays(1), Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InferenceRetention(Duration.ofDays(-1), Duration.ofDays(1), Duration.ofMinutes(1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
