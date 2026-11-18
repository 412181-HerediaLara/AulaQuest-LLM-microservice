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
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El reindexado vuelve a vectorizar el texto guardado de una fuente con el modelo vigente, sin
 * cobrarle al alumno; si algo falla posterga la fuente según sus fallos seguidos y no rompe la vuelta. */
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
  void anEmbeddingFailurePostponesTheSourceByItsConsecutiveFailures() {
    stale();
    when(embeddings.embedBatch(anyList(), any(Duration.class), any())).thenThrow(new IllegalStateException("caído"));
    when(queue.postponeAfterFailure(eq(SOURCE), eq(TOKEN), any())).thenReturn(OptionalInt.of(2));

    assertThat(worker.processNext()).isTrue();

    verify(queue, never()).replaceVectors(any(), any(), anyList(), any());
    ArgumentCaptor<IntFunction<Duration>> wait = ArgumentCaptor.captor();
    verify(queue).postponeAfterFailure(eq(SOURCE), eq(TOKEN), wait.capture());
    assertThat(wait.getValue().apply(1)).isEqualTo(Duration.ofMinutes(5));
    assertThat(wait.getValue().apply(2)).isEqualTo(Duration.ofMinutes(10));
  }

  @Test
  void aFailureOnAClaimThatIsNoLongerMineStillEndsTheRound() {
    stale();
    when(embeddings.embedBatch(anyList(), any(Duration.class), any())).thenThrow(new IllegalStateException("caído"));
    when(queue.postponeAfterFailure(any(), any(), any())).thenReturn(OptionalInt.empty());

    assertThat(worker.processNext()).isTrue();
  }

  @Test
  void theWaitDoublesUntilTheAttemptsRunOut() {
    assertThat(NotebookReindexWorker.waitAfter(1)).isEqualTo(Duration.ofMinutes(5));
    assertThat(NotebookReindexWorker.waitAfter(4)).isEqualTo(Duration.ofMinutes(40));
    assertThat(NotebookReindexWorker.waitAfter(NotebookReindexWorker.MAX_ATTEMPTS))
        .isEqualTo(NotebookReindexWorker.EXHAUSTED_WAIT);
  }

  @Test
  void aSuccessDoesNotCountAFailure() {
    stale();
    var vector = new float[] {1f};
    when(embeddings.embedBatch(anyList(), any(Duration.class), any()))
        .thenReturn(List.of(new EmbeddingResult(vector, "p", "modelo-2", 1), new EmbeddingResult(vector, "p", "modelo-2", 1)));
    when(queue.replaceVectors(any(), any(), anyList(), anyString())).thenReturn(true);

    worker.processNext();

    verify(queue, never()).postponeAfterFailure(any(), any(), any());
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
    when(queue.postponeAfterFailure(any(), any(), any())).thenReturn(OptionalInt.of(1));

    worker.processNext();

    verify(queue, never()).replaceVectors(any(), any(), anyList(), any());
    verify(queue).postponeAfterFailure(eq(SOURCE), eq(TOKEN), any());
  }

  @Test
  void aStoredChunkCountMismatchIsCountedAsAFailure() {
    stale();
    var vector = new float[] {1f};
    when(embeddings.embedBatch(anyList(), any(Duration.class), any())).thenReturn(
        List.of(new EmbeddingResult(vector, "p", "m", 1), new EmbeddingResult(vector, "p", "m", 1)));
    when(queue.replaceVectors(any(), any(), anyList(), anyString()))
        .thenThrow(new IllegalStateException("fragmentos"));
    when(queue.postponeAfterFailure(any(), any(), any())).thenReturn(OptionalInt.of(1));

    assertThat(worker.processNext()).isTrue();

    verify(queue).postponeAfterFailure(eq(SOURCE), eq(TOKEN), any());
  }

  // Sin traza en el MDC el Gateway rechaza la vectorización antes de despacharla.
  @Test
  void reembedsUnderAValidTraceAndRestoresTheMdcAfter() {
    stale();
    var seen = new java.util.HashMap<String, String>();
    when(embeddings.embedBatch(anyList(), any(Duration.class), any())).thenAnswer(call -> {
      seen.putAll(org.slf4j.MDC.getCopyOfContextMap());
      return List.of(new EmbeddingResult(new float[] {1f}, "p", "modelo-2", 1),
          new EmbeddingResult(new float[] {1f}, "p", "modelo-2", 1));
    });
    when(queue.replaceVectors(any(), any(), anyList(), anyString())).thenReturn(true);

    assertThat(worker.processNext()).isTrue();

    assertThat(TraceContext.isValidRequestId(seen.get(TraceContext.REQUEST_ID_MDC_KEY))).isTrue();
    assertThat(TraceContext.isValidTraceparent(seen.get(TraceContext.TRACEPARENT_MDC_KEY))).isTrue();
    assertThat(seen).containsEntry(TraceContext.COURSE_COHORT_ID_MDC_KEY, COURSE.toString());
    assertThat(org.slf4j.MDC.get(TraceContext.REQUEST_ID_MDC_KEY)).isNull();
  }
}
