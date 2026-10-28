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

  @Test
  void leavesTheReserveFreeWhenAnotherCandidateFollows() {
    var operation = new TutorOperation(Duration.ofMillis(2000), 3, 3, Duration.ofMillis(800), now::get);
    operation.followedByAnother(true);
    assertThat(operation.startAttempt(Duration.ofMillis(2000))).isEqualTo(Duration.ofMillis(1200));
    now.addAndGet(Duration.ofMillis(1200).toNanos());
    operation.followedByAnother(false);
    assertThat(operation.startAttempt(Duration.ofMillis(2000))).isEqualTo(Duration.ofMillis(800));
  }

  @Test
  void remembersWhenTheReserveSetTheAttemptCap() {
    var operation = new TutorOperation(Duration.ofMillis(3000), 3, 3, Duration.ofMillis(800), now::get);
    operation.followedByAnother(true);
    operation.startAttempt(Duration.ofMillis(5000));
    assertThat(operation.attemptCutByReserve()).isTrue();
    operation.startAttempt(Duration.ofMillis(1000));
    assertThat(operation.attemptCutByReserve()).isFalse();
    operation.followedByAnother(false);
    operation.startAttempt(Duration.ofMillis(5000));
    assertThat(operation.attemptCutByReserve()).isFalse();
  }

  @Test
  void doesNotSplitTimeThatWouldCutBothCandidates() {
    var operation = new TutorOperation(Duration.ofMillis(1700), 3, 3, Duration.ofMillis(800), now::get);
    operation.followedByAnother(true);
    assertThat(operation.startAttempt(Duration.ofMillis(2000))).isEqualTo(Duration.ofMillis(1700));
  }

  @Test
  void usesWhatIsLeftWhenThereIsNoRoomForTheReserve() {
    var operation = new TutorOperation(Duration.ofMillis(1000), 3, 3, Duration.ofMillis(800), now::get);
    operation.followedByAnother(true);
    assertThat(operation.startAttempt(Duration.ofMillis(2000))).isEqualTo(Duration.ofMillis(1000));
  }

  @Test
  void keepsThePerAttemptCapWhenItIsShorterThanTheReservedSplit() {
    var operation = new TutorOperation(Duration.ofMillis(2500), 3, 3, Duration.ofMillis(800), now::get);
    operation.followedByAnother(true);
    assertThat(operation.startAttempt(Duration.ofMillis(500))).isEqualTo(Duration.ofMillis(500));
  }

  @Test
  void rejectsNegativeOrMissingReserve() {
    assertThatThrownBy(() -> new TutorOperation(Duration.ofSeconds(1), 3, 3, Duration.ofMillis(-1), now::get))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TutorOperation(Duration.ofSeconds(1), 3, 3, null, now::get))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private TutorOperation operation() {
    return new TutorOperation(Duration.ofMillis(2500), 3, 3, now::get);
  }
}
