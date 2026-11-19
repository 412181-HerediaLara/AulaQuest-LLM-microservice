package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationOrphanRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationOrphanRunPort.Orphan;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationResultPublisher;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class CalibrationRunReaperTest {
  private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");
  private static final Duration BUDGET = Duration.ofMinutes(20);

  private final CalibrationOrphanRunPort orphans = mock(CalibrationOrphanRunPort.class);
  private final CalibrationRunQueuePort runs = mock(CalibrationRunQueuePort.class);
  private final CalibrationResultPublisher publisher = mock(CalibrationResultPublisher.class);
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final CalibrationRunReaper reaper = new CalibrationRunReaper(orphans, runs, publisher, organizations,
      new CalibrationTimingProperties(90_000, BUDGET.toMillis()), Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void looksForRunsStartedMoreThanTwoTimeBudgetsAgo() {
    when(orphans.findRunningStartedBefore(any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(List.of());

    assertThat(reaper.failAbandonedRuns()).isZero();

    var cutoff = ArgumentCaptor.forClass(Instant.class);
    verify(orphans).findRunningStartedBefore(cutoff.capture(), eq(20));
    assertThat(cutoff.getValue()).isEqualTo(NOW.minus(Duration.ofMinutes(40)));
    verify(publisher, never()).failAndPublish(any(), any(), any(), any());
  }

  @Test
  void failsEveryAbandonedRunWithAClearDiagnosticAndPublishesItsCourse() {
    var first = new Orphan(UUID.randomUUID(), UUID.randomUUID());
    var platform = new Orphan(UUID.randomUUID(), null);
    when(orphans.findRunningStartedBefore(any(), org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(List.of(first, platform));
    when(runs.organizationOfRun(any())).thenReturn(Optional.empty());

    assertThat(reaper.failAbandonedRuns()).isEqualTo(2);

    var detail = ArgumentCaptor.forClass(String.class);
    verify(publisher).failAndPublish(eq(first.runId()), eq(first.courseId()),
        eq("CALIBRATION_RUN_ABANDONED"), detail.capture());
    verify(publisher).failAndPublish(eq(platform.runId()), eq(null), eq("CALIBRATION_RUN_ABANDONED"), any());
    assertThat(detail.getValue()).contains("se interrumpió").contains("Lanzá una calibración nueva");
  }

  @Test
  void closesEachRunInsideItsOrganization() {
    var run = new Orphan(UUID.randomUUID(), UUID.randomUUID());
    UUID organization = UUID.randomUUID();
    when(orphans.findRunningStartedBefore(any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(List.of(run));
    when(runs.organizationOfRun(run.runId())).thenReturn(Optional.of(organization));
    var seen = new AtomicReference<Optional<UUID>>();
    doAnswer(call -> {
      seen.set(OrganizationScopeContext.current());
      return null;
    }).when(publisher).failAndPublish(any(), any(), any(), any());

    reaper.failAbandonedRuns();

    assertThat(seen.get()).contains(organization);
    assertThat(OrganizationScopeContext.current()).isEmpty();
  }

  @Test
  void aRunThatCannotBeClosedDoesNotStopTheOthers() {
    var broken = new Orphan(UUID.randomUUID(), UUID.randomUUID());
    var healthy = new Orphan(UUID.randomUUID(), UUID.randomUUID());
    when(orphans.findRunningStartedBefore(any(), org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(List.of(broken, healthy));
    when(runs.organizationOfRun(any())).thenReturn(Optional.empty());
    doThrow(new IllegalStateException("db caída")).when(publisher)
        .failAndPublish(eq(broken.runId()), any(), any(), any());

    assertThat(reaper.failAbandonedRuns()).isEqualTo(1);

    verify(publisher).failAndPublish(eq(healthy.runId()), eq(healthy.courseId()), any(), any());
  }
}
