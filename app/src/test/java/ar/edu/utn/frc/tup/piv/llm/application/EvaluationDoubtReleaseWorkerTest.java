package ar.edu.utn.frc.tup.piv.llm.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationDoubtReleaseService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.EvaluationDoubtReleaseWorker;
import org.junit.jupiter.api.Test;

class EvaluationDoubtReleaseWorkerTest {
  private final EvaluationDoubtReleaseService releases = mock(EvaluationDoubtReleaseService.class);
  private final EvaluationDoubtReleaseWorker worker = new EvaluationDoubtReleaseWorker(releases);

  @Test
  void itReleasesDueDoubtsOneByOneUntilNoneIsLeft() {
    when(releases.releaseNextDue()).thenReturn(true, true, false);

    worker.releaseDue();

    verify(releases, times(3)).releaseNextDue();
  }

  @Test
  void aFailureCutsThePassWithoutPropagatingAndTheNextPassRetries() {
    when(releases.releaseNextDue())
        .thenThrow(new IllegalStateException("outbox caído"))
        .thenReturn(true, false);

    worker.releaseDue();
    verify(releases, times(1)).releaseNextDue();

    worker.releaseDue();
    verify(releases, times(3)).releaseNextDue();
  }
}
