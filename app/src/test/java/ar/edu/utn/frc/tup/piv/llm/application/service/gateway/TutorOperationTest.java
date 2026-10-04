package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TutorOperationTest {
  private final AtomicLong now = new AtomicLong(1_000_000_000L);

  @Test
  void carriesOneDeadlineAcrossCandidatesAndAttempts() {
    var operation = operation();
    assertThat(operation.examineCandidate()).isTrue();
    assertThat(operation.startAttempt(Duration.ofMillis(2500))).isEqualTo(Duration.ofMillis(2500));
    now.addAndGet(Duration.ofMillis(700).toNanos());
    assertThat(operation.examineCandidate()).isTrue();
    assertThat(operation.startAttempt(Duration.ofMillis(2500))).isEqualTo(Duration.ofMillis(1800));
    now.addAndGet(Duration.ofMillis(900).toNanos());
    assertThat(operation.examineCandidate()).isTrue();
    assertThat(operation.startAttempt(Duration.ofMillis(2500))).isEqualTo(Duration.ofMillis(900));
    assertThat(operation.examineCandidate()).isFalse();
    assertThat(operation.startAttempt(Duration.ofMillis(2500))).isZero();
    assertThat(operation.candidates()).isEqualTo(3);
    assertThat(operation.attempts()).isEqualTo(3);
  }

  @Test
  void stopsAtExpiryAndDoesNotCreateZeroMillisecondTimeout() {
    var operation = operation();
    now.addAndGet(Duration.ofMillis(2500).toNanos() - 1);
    assertThat(operation.remaining()).isZero();
    assertThat(operation.examineCandidate()).isFalse();
    assertThat(operation.startAttempt(Duration.ofSeconds(1))).isZero();
  }

  @Test
  void rejectsNonRepresentableAndNonPositiveLimits() {
    assertThatThrownBy(() -> new TutorOperation(Duration.ofNanos(1), 3, 3, now::get))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TutorOperation(Duration.ofSeconds(1), 0, 3, now::get))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TutorOperation(Duration.ofSeconds(1), 3, 0, now::get))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private TutorOperation operation() {
    return new TutorOperation(Duration.ofMillis(2500), 3, 3, now::get);
  }
}
