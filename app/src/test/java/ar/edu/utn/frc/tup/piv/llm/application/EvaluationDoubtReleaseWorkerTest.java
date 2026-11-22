package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationDoubtReleaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.worker.EvaluationDoubtReleaseWorker;
import ar.edu.utn.frc.tup.piv.llm.application.worker.ReleaseSettings;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EvaluationDoubtReleaseWorkerTest {
  private static final Instant T0 = Instant.parse("2026-11-19T12:00:00Z");
  private final EvaluationDoubtReleaseService releases = mock(EvaluationDoubtReleaseService.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final EvaluationMetrics metrics = new EvaluationMetrics(registry);
  private final MutableClock clock = new MutableClock(T0);
  private final EvaluationDoubtReleaseWorker worker = new EvaluationDoubtReleaseWorker(releases, metrics, clock,
      new ReleaseSettings(2, Duration.ofMinutes(1), Duration.ofMinutes(15), 3, Duration.ofMinutes(5)));
  private final UUID poisoned = UUID.randomUUID();
  private final UUID first = UUID.randomUUID();
  private final UUID second = UUID.randomUUID();
  private final UUID third = UUID.randomUUID();

  /** Lo que lista la base: las vencidas sin las excluidas, de la más vieja a la más nueva, hasta el límite. */
  private void database(UUID... due) {
    when(releases.dueAttempts(anyCollection(), anyInt())).thenAnswer(call -> {
      Collection<UUID> excluded = call.getArgument(0);
      int limit = call.getArgument(1);
      return List.of(due).stream().filter(id -> !excluded.contains(id)).limit(limit).toList();
    });
  }

  private double gauge(String name) {
    return registry.get(name).gauge().value();
  }

  @Test
  void itReleasesEveryDueDoubtInBatchesUntilNoneIsLeft() {
    database(first, second, third);

    worker.releaseDue();

    verify(releases).releaseDue(first);
    verify(releases).releaseDue(second);
    verify(releases).releaseDue(third);
  }

  @Test
  void aDoubtThatAlwaysFailsDoesNotStopTheOtherOnesNorTheNextPasses() {
    database(poisoned, first, second, third);
    when(releases.releaseDue(poisoned)).thenThrow(new IllegalStateException("se rompe siempre"));

    assertThatCode(worker::releaseDue).doesNotThrowAnyException();

    verify(releases).releaseDue(first);
    verify(releases).releaseDue(second);
    verify(releases).releaseDue(third);
    verify(releases, times(1)).releaseDue(poisoned);
    assertThat(registry.get(EvaluationMetrics.RELEASE_FAILURES_COUNTER).counter().count()).isEqualTo(1d);
  }

  @Test
  void theFailingDoubtIsSkippedWhileItsBackoffRunsAndRetriedAfterwards() {
    database(poisoned, first);
    when(releases.releaseDue(poisoned)).thenThrow(new IllegalStateException("se rompe siempre"));
    worker.releaseDue();

    clock.advance(Duration.ofSeconds(59));
    worker.releaseDue();
    verify(releases, times(1)).releaseDue(poisoned);

    clock.advance(Duration.ofSeconds(1));
    worker.releaseDue();
    verify(releases, times(2)).releaseDue(poisoned);

    // La segunda falla duplica la espera: a 1 minuto todavía no se vuelve a intentar.
    clock.advance(Duration.ofMinutes(1));
    worker.releaseDue();
    verify(releases, times(2)).releaseDue(poisoned);
    clock.advance(Duration.ofMinutes(1));
    worker.releaseDue();
    verify(releases, times(3)).releaseDue(poisoned);
  }

  @Test
  void theExcludedAttemptsAreTheOnesStillWaiting() {
    database(poisoned, first);
    when(releases.releaseDue(poisoned)).thenThrow(new IllegalStateException("se rompe siempre"));
    worker.releaseDue();

    worker.releaseDue();

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<UUID>> excluded = ArgumentCaptor.forClass(Collection.class);
    verify(releases, org.mockito.Mockito.atLeastOnce()).dueAttempts(excluded.capture(), eq(2));
    assertThat(excluded.getAllValues().get(excluded.getAllValues().size() - 1)).contains(poisoned);
  }

  @Test
  void afterTheConfiguredFailuresTheDoubtIsMarkedForAlarmAndKeepsBeingRetried() {
    database(poisoned);
    when(releases.releaseDue(poisoned)).thenThrow(new IllegalStateException("se rompe siempre"));
    when(releases.overdueCount(any())).thenReturn(1L);

    for (int i = 0; i < 3; i++) {
      worker.releaseDue();
      clock.advance(Duration.ofMinutes(20));
    }

    assertThat(gauge(EvaluationMetrics.RELEASE_ALARMED_GAUGE)).isEqualTo(1d);
    worker.releaseDue();
    verify(releases, times(4)).releaseDue(poisoned);
  }

  @Test
  void aDoubtThatRecoversStopsBeingAlarmed() {
    database(poisoned);
    when(releases.releaseDue(poisoned)).thenThrow(new IllegalStateException("x"))
        .thenThrow(new IllegalStateException("x")).thenThrow(new IllegalStateException("x")).thenReturn(true);
    for (int i = 0; i < 3; i++) {
      worker.releaseDue();
      clock.advance(Duration.ofMinutes(20));
    }
    assertThat(gauge(EvaluationMetrics.RELEASE_ALARMED_GAUGE)).isEqualTo(1d);

    worker.releaseDue();

    assertThat(gauge(EvaluationMetrics.RELEASE_ALARMED_GAUGE)).isZero();
  }

  @Test
  void overdueNotesBeyondTheGraceRaiseTheGaugeAndAreCountedFromTheCutOff() {
    database();
    when(releases.overdueCount(T0.minus(Duration.ofMinutes(5)))).thenReturn(4L);

    worker.releaseDue();

    assertThat(gauge(EvaluationMetrics.RELEASE_OVERDUE_GAUGE)).isEqualTo(4d);
  }

  @Test
  void withNothingOverdueTheGaugeIsZero() {
    database();
    when(releases.overdueCount(any())).thenReturn(0L);

    worker.releaseDue();

    assertThat(gauge(EvaluationMetrics.RELEASE_OVERDUE_GAUGE)).isZero();
  }

  @Test
  void ifListingFailsThePassEndsWithoutPropagatingAndTheNextPassRetries() {
    when(releases.dueAttempts(anyCollection(), anyInt())).thenThrow(new IllegalStateException("base caída"))
        .thenReturn(List.of(first), List.of());

    assertThatCode(worker::releaseDue).doesNotThrowAnyException();
    worker.releaseDue();

    verify(releases).releaseDue(first);
  }

  @Test
  void ifCountingFailsThePassStillEndsAndTheGaugeSaysItCouldNotBeRead() {
    database();
    when(releases.overdueCount(any())).thenThrow(new IllegalStateException("base caída"));

    assertThatCode(worker::releaseDue).doesNotThrowAnyException();

    assertThat(gauge(EvaluationMetrics.RELEASE_OVERDUE_GAUGE)).isEqualTo(-1d);
  }

  @Test
  void anAttemptTakenByAnotherTransactionIsNotListedAgainInTheSamePass() {
    database(first);
    when(releases.releaseDue(first)).thenReturn(false);

    worker.releaseDue();

    verify(releases, times(1)).releaseDue(first);
  }

  @Test
  void anInvalidConfigurationFailsAtStartup() {
    Duration minute = Duration.ofMinutes(1);
    assertThatThrownBy(() -> new ReleaseSettings(0, minute, minute, 3, minute)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReleaseSettings(1, minute, minute, 0, minute)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReleaseSettings(1, minute, minute, 3, minute.negated()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReleaseSettings(1, Duration.ZERO, minute, 3, minute))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReleaseSettings(1, minute.multipliedBy(2), minute, 3, minute))
        .isInstanceOf(IllegalArgumentException.class);
    verify(releases, never()).releaseDue(any());
  }

  /** Reloj que se mueve a mano. */
  private static final class MutableClock extends Clock {
    private Instant now;

    MutableClock(Instant start) {
      this.now = start;
    }

    void advance(Duration by) {
      now = now.plus(by);
    }

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
