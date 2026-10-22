package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import org.junit.jupiter.api.Test;

/** El worker corre un trabajo por ciclo y purga los cerrados hace 7 días. */
class EvaluatorAuthoringWorkerTest {
  private final AuthoringJobRunner runner = mock(AuthoringJobRunner.class);
  private final AuthoringJobStore store = mock(AuthoringJobStore.class);
  private final EvaluatorAuthoringWorker worker = new EvaluatorAuthoringWorker(runner, store);

  @Test
  void dispatchRunsOneJob() {
    worker.dispatch();

    verify(runner).runNext();
  }

  @Test
  void purgeDeletesJobsClosedLongAgo() {
    when(store.purgeFinishedBefore(EvaluatorAuthoringWorker.RETENTION)).thenReturn(2).thenReturn(0);

    worker.purge();
    worker.purge();

    verify(store, org.mockito.Mockito.times(2)).purgeFinishedBefore(EvaluatorAuthoringWorker.RETENTION);
  }
}
