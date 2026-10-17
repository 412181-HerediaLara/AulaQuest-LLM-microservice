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
  void dispatchesAClaimedQueuedRunToTheExecutor() {
    var runs = mock(CalibrationRunQueuePort.class);
    var executor = mock(RealCalibrationExecutor.class);
    UUID runId = UUID.randomUUID();
    when(runs.claimNextQueuedRunId()).thenReturn(Optional.of(runId));

    new CalibrationRunWorker(runs, executor).dispatch();

    verify(executor).execute(runId);
  }

  @Test
  void skipsWhenNoRunIsClaimable() {
    var runs = mock(CalibrationRunQueuePort.class);
    var executor = mock(RealCalibrationExecutor.class);
    when(runs.claimNextQueuedRunId()).thenReturn(Optional.empty());

    new CalibrationRunWorker(runs, executor).dispatch();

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
    var worker = new CalibrationRunWorker(runs, executor);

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
