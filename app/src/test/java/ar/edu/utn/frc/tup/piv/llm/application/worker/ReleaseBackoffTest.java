package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReleaseBackoffTest {
  private static final Instant T0 = Instant.parse("2026-11-19T12:00:00Z");
  private final ReleaseBackoff backoff = new ReleaseBackoff(Duration.ofMinutes(1), Duration.ofMinutes(15), 3);
  private final UUID attempt = UUID.randomUUID();

  @Test
  void theWaitDoublesWithEachFailureUpToTheMaximum() {
    Instant now = T0;
    long[] expectedMinutes = {1, 2, 4, 8, 15, 15, 15};
    for (int i = 0; i < expectedMinutes.length; i++) {
      assertThat(backoff.failed(attempt, now)).isEqualTo(i + 1);
      assertThat(backoff.waiting(now.plus(Duration.ofMinutes(expectedMinutes[i])).minusSeconds(1))).contains(attempt);
      assertThat(backoff.waiting(now.plus(Duration.ofMinutes(expectedMinutes[i])))).isEmpty();
      now = now.plus(Duration.ofMinutes(expectedMinutes[i]));
    }
  }

  @Test
  void aHugeNumberOfFailuresDoesNotOverflow() {
    for (int i = 0; i < 200; i++) {
      backoff.failed(attempt, T0);
    }

    assertThat(backoff.waiting(T0.plus(Duration.ofMinutes(15)).minusSeconds(1))).contains(attempt);
    assertThat(backoff.waiting(T0.plus(Duration.ofMinutes(15)))).isEmpty();
  }

  @Test
  void aFailingAttemptIsAlarmedFromTheConfiguredNumberOfFailuresOn() {
    backoff.failed(attempt, T0);
    backoff.failed(attempt, T0);
    assertThat(backoff.alarmedCount()).isZero();

    int third = backoff.failed(attempt, T0);

    assertThat(backoff.isAlarmed(third)).isTrue();
    assertThat(backoff.alarmedCount()).isEqualTo(1);
  }

  @Test
  void aSuccessClearsTheAttempt() {
    backoff.failed(attempt, T0);
    backoff.failed(attempt, T0);
    backoff.failed(attempt, T0);

    backoff.succeeded(attempt);

    assertThat(backoff.waiting(T0)).isEmpty();
    assertThat(backoff.alarmedCount()).isZero();
    assertThat(backoff.failed(attempt, T0)).isEqualTo(1);
  }

  @Test
  void forgetResolvedDropsOnlyWhoseWaitEndedAndAreNoLongerDue() {
    UUID resolved = UUID.randomUUID();
    UUID stillDue = UUID.randomUUID();
    UUID waiting = UUID.randomUUID();
    backoff.failed(resolved, T0);
    backoff.failed(stillDue, T0);
    backoff.failed(waiting, T0.plus(Duration.ofMinutes(5)));
    Instant later = T0.plus(Duration.ofMinutes(2));

    backoff.forgetResolved(later, Set.of(stillDue));

    assertThat(backoff.failed(resolved, later)).as("olvidada").isEqualTo(1);
    assertThat(backoff.failed(stillDue, later)).as("sigue vencida").isEqualTo(2);
    assertThat(backoff.failed(waiting, later)).as("todavía espera").isEqualTo(2);
  }
}
