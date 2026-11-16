package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookReindexPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookReindexPort.Stale;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El reindexado vuelve a vectorizar el texto guardado de una fuente con el modelo vigente, sin
 * cobrarle al alumno; si algo falla deja el reclamo para que venza y no rompe la vuelta. */
class NotebookReindexWorkerTest {
  private static final UUID SOURCE = UUID.randomUUID();
  private static final UUID TOKEN = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();

  private final NotebookReindexPort queue = mock(NotebookReindexPort.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final NotebookReindexWorker worker = new NotebookReindexWorker(queue, embeddings, new FixedOrganizationScope());

  private void stale() {
    when(queue.claimStale(any(Duration.class))).thenReturn(Optional.of(
        new Stale(SOURCE, TOKEN, COURSE, TestOrganization.ID, List.of("uno", "dos"))));
  }

  @Test
  void doesNothingWhenNoSourceIsStale() {
    when(queue.claimStale(any(Duration.class))).thenReturn(Optional.empty());

    assertThat(worker.processNext()).isFalse();

    verify(queue, never()).replaceVectors(any(), any(), anyList(), anyString());
  }

  @Test
  void reembedsTheStoredTextAndReplacesTheVectorsWithTheNewModel() {
    stale();
    float[] vector = {1f};
    when(embeddings.embedBatch(eq(List.of("uno", "dos")), any(Duration.class), any())).thenReturn(
        List.of(new EmbeddingResult(vector, "p", "modelo-2", 1), new EmbeddingResult(vector, "p", "modelo-2", 1)));
    when(queue.replaceVectors(eq(SOURCE), eq(TOKEN), anyList(), eq("modelo-2"))).thenReturn(true);

    assertThat(worker.processNext()).isTrue();

    verify(queue).replaceVectors(SOURCE, TOKEN, List.of(vector, vector), "modelo-2");
  }

  @Test
  void keepsGoingWhenTheSourceChangedMeanwhile() {
    stale();
    when(embeddings.embedBatch(anyList(), any(Duration.class), any())).thenReturn(
        List.of(new EmbeddingResult(new float[] {1f}, "p", "modelo-2", 1), new EmbeddingResult(new float[] {1f}, "p", "modelo-2", 1)));
    when(queue.replaceVectors(any(), any(), anyList(), anyString())).thenReturn(false);

    assertThat(worker.processNext()).isTrue();
  }

  @Test
  void anEmbeddingFailurePostponesTheSourceWithAGrowingWait() {
    stale();
    when(embeddings.embedBatch(anyList(), any(Duration.class), any())).thenThrow(new IllegalStateException("caído"));

    assertThat(worker.processNext()).isTrue();
    assertThat(worker.processNext()).isTrue();

    verify(queue, never()).replaceVectors(any(), any(), anyList(), any());
    verify(queue).postpone(SOURCE, TOKEN, Duration.ofMinutes(5));
    verify(queue).postpone(SOURCE, TOKEN, Duration.ofMinutes(10));
  }

  @Test
  void theWaitDoublesUntilTheAttemptsRunOut() {
    assertThat(NotebookReindexWorker.waitAfter(1)).isEqualTo(Duration.ofMinutes(5));
    assertThat(NotebookReindexWorker.waitAfter(4)).isEqualTo(Duration.ofMinutes(40));
    assertThat(NotebookReindexWorker.waitAfter(NotebookReindexWorker.MAX_ATTEMPTS))
        .isEqualTo(NotebookReindexWorker.EXHAUSTED_WAIT);
  }

  @Test
  void aSuccessAfterAFailureStartsTheWaitOverAgain() {
    stale();
    var vector = new float[] {1f};
    when(embeddings.embedBatch(anyList(), any(Duration.class), any()))
        .thenThrow(new IllegalStateException("caído"))
        .thenReturn(List.of(new EmbeddingResult(vector, "p", "modelo-2", 1), new EmbeddingResult(vector, "p", "modelo-2", 1)))
        .thenThrow(new IllegalStateException("caído"));
    when(queue.replaceVectors(any(), any(), anyList(), anyString())).thenReturn(true);

    worker.processNext();
    worker.processNext();
    worker.processNext();

    verify(queue, org.mockito.Mockito.times(2)).postpone(SOURCE, TOKEN, Duration.ofMinutes(5));
  }

  @Test
  void aPollNeverPropagatesAnUnexpectedFailure() {
    when(queue.claimStale(any(Duration.class))).thenThrow(new IllegalStateException("db caída"));

    worker.poll();

    verify(queue).claimStale(any(Duration.class));
  }

  @Test
  void aBatchWithoutOneVectorPerChunkIsPostponedInsteadOfRetriedForever() {
    stale();
    when(embeddings.embedBatch(anyList(), any(Duration.class), any())).thenReturn(
        List.of(new EmbeddingResult(new float[] {1f}, "p", "modelo-2", 1)));

    worker.processNext();

    verify(queue, never()).replaceVectors(any(), any(), anyList(), any());
    verify(queue).postpone(SOURCE, TOKEN, Duration.ofMinutes(5));
  }

  @Test
  void aSourceThatChangedForgetsItsFailures() {
    stale();
    var vector = new float[] {1f};
    when(embeddings.embedBatch(anyList(), any(Duration.class), any()))
        .thenThrow(new IllegalStateException("caído"))
        .thenReturn(List.of(new EmbeddingResult(vector, "p", "m", 1), new EmbeddingResult(vector, "p", "m", 1)))
        .thenThrow(new IllegalStateException("caído"));
    when(queue.replaceVectors(any(), any(), anyList(), anyString())).thenReturn(false);

    worker.processNext();
    worker.processNext();
    worker.processNext();

    verify(queue, org.mockito.Mockito.times(2)).postpone(SOURCE, TOKEN, Duration.ofMinutes(5));
  }
}
