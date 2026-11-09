package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RealCalibrationExecutor;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationRunWorkerTest {
  @Test
  void claimedExecutionHasItsOwnTraceAndRestoresTheCallerEvenOnFailure() {
    var runs = mock(CalibrationRunQueuePort.class);
    var executor = mock(RealCalibrationExecutor.class);
    UUID run = UUID.randomUUID();
    when(runs.claimNextQueuedRunId()).thenReturn(Optional.of(run));
    var seen = new java.util.concurrent.atomic.AtomicReference<java.util.Map<String, String>>();
    doAnswer(invocation -> {
      seen.set(org.slf4j.MDC.getCopyOfContextMap());
      throw new IllegalStateException("synthetic");
    }).when(executor).execute(run);
    var previous = org.slf4j.MDC.getCopyOfContextMap();
    var worker = new CalibrationRunWorker(runs, executor, new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());
    try {
      org.slf4j.MDC.put("requestId", "caller");
      org.slf4j.MDC.put("traceparent", "caller-trace");
      var caller = org.slf4j.MDC.getCopyOfContextMap();
      org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, worker::dispatch);
      org.assertj.core.api.Assertions.assertThat(seen.get().get("requestId")).isEqualTo(run.toString());
      org.assertj.core.api.Assertions.assertThat(
          ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext.isValidTraceparent(seen.get().get("traceparent"))).isTrue();
      org.assertj.core.api.Assertions.assertThat(org.slf4j.MDC.getCopyOfContextMap()).isEqualTo(caller);
    } finally {
      worker.stop();
      if (previous == null) {
        org.slf4j.MDC.clear();
      } else {
        org.slf4j.MDC.setContextMap(previous);
      }
    }
  }
  @Test
  void dispatchesAClaimedQueuedRunToTheExecutor() {
    var runs = mock(CalibrationRunQueuePort.class);
    var executor = mock(RealCalibrationExecutor.class);
    UUID runId = UUID.randomUUID();
    when(runs.claimNextQueuedRunId()).thenReturn(Optional.of(runId));

    new CalibrationRunWorker(runs, executor, new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()).dispatch();

    verify(executor).execute(runId);
  }

  @Test
  void aRunExecutesInTheOrganizationOfItsModelAndLeavesNoneBehind() {
    var runs = mock(CalibrationRunQueuePort.class);
    var executor = mock(RealCalibrationExecutor.class);
    var organizations = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
    UUID runId = UUID.randomUUID();
    UUID organization = UUID.randomUUID();
    when(runs.claimNextQueuedRunId()).thenReturn(Optional.of(runId));
    when(runs.organizationOfRun(runId)).thenReturn(Optional.of(organization));
    var seen = new java.util.concurrent.atomic.AtomicReference<Optional<UUID>>();
    doAnswer(invocation -> {
      seen.set(organizations.organizationId());
      return null;
    }).when(executor).execute(runId);

    new CalibrationRunWorker(runs, executor, organizations).dispatch();

    org.assertj.core.api.Assertions.assertThat(seen.get()).contains(organization);
    org.assertj.core.api.Assertions.assertThat(organizations.organizationId()).isEmpty();
  }

  @Test
  void skipsWhenNoRunIsClaimable() {
    var runs = mock(CalibrationRunQueuePort.class);
    var executor = mock(RealCalibrationExecutor.class);
    when(runs.claimNextQueuedRunId()).thenReturn(Optional.empty());

    new CalibrationRunWorker(runs, executor, new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()).dispatch();

    verify(executor, never()).execute(any());
  }

  @Test
  void theScheduledTickRunsInItsOwnThreadAndDoesNotStackRuns() throws Exception {
    var runs = mock(CalibrationRunQueuePort.class);
    var executor = mock(RealCalibrationExecutor.class);
    var release = new CountDownLatch(1);
    var thread = new String[1];
    when(runs.claimNextQueuedRunId()).thenReturn(Optional.of(UUID.randomUUID()));
    doAnswer(invocation -> {
      thread[0] = Thread.currentThread().getName();
      release.await(5, TimeUnit.SECONDS);
      return null;
    }).when(executor).execute(any());
    var worker = new CalibrationRunWorker(runs, executor, new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());

    worker.tick();
    verify(executor, timeout(2000)).execute(any());
    worker.tick();
    release.countDown();

    // The second tick found the lane busy: the run is not executed twice at once.
    verify(executor, after(200).times(1)).execute(any());
    org.assertj.core.api.Assertions.assertThat(thread[0]).isEqualTo("calibration-run");
    worker.stop();
  }
}
