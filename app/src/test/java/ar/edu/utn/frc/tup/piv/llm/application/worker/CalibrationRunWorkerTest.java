package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RealCalibrationExecutor;
import java.util.Optional;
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
}
