package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RagReindexWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;

/** #3948: reglas del lote y del worker sin base de datos. */
class RagReindexWorkerTest {
  private final RagReindexStore store = mock(RagReindexStore.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final RagReindexService service = new RagReindexService(store, embeddings, 2, 1000);

  @BeforeEach
  void claimsRemainOwned() {
    when(store.renew(anyList(), any())).thenReturn(true);
    when(store.update(anyList())).thenAnswer(invocation -> ((List<?>) invocation.getArgument(0)).size());
  }

  @Test
  void onlyChunksThatGotAVectorAreUpdatedWithTheModelThatGeneratedIt() {
    UUID a = UUID.randomUUID();
    UUID b = UUID.randomUUID();
    when(store.claimBatch(2))
        .thenReturn(
            List.of(new RagReindexStore.PendingChunk(a, "uno"),
                new RagReindexStore.PendingChunk(b, "dos")));
    when(embeddings.embedBatch(anyList(), any()))
        .thenReturn(
            Arrays.asList(new EmbeddingResult(new float[768], "onnx-local", "e5"), null));

    assertThat(service.reindexNextBatch()).isEqualTo(1);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<RagReindexStore.EmbeddedChunk>> updated =
        ArgumentCaptor.forClass(List.class);
    verify(store).update(updated.capture());
    assertThat(updated.getValue()).singleElement().satisfies(chunk -> {
      assertThat(chunk.id()).isEqualTo(a);
      assertThat(chunk.embeddingModel()).isEqualTo("onnx-local:e5");
    });
  }

  @Test
  void aBatchOfSeveralCoursesKeepsEveryClaimAliveAndSavesEachCourseOnItsOwn() {
    UUID courseA = UUID.randomUUID();
    UUID courseB = UUID.randomUUID();
    var first = new RagReindexStore.PendingChunk(UUID.randomUUID(), "uno", courseA);
    var second = new RagReindexStore.PendingChunk(UUID.randomUUID(), "dos", courseB);
    when(store.claimBatch(2)).thenReturn(List.of(first, second));
    when(embeddings.embedBatch(anyList(), any()))
        .thenReturn(List.of(new EmbeddingResult(new float[768], "onnx-local", "e5")));

    assertThat(service.reindexNextBatch()).isEqualTo(2);

    // El lote completo se renueva por el plazo de los dos cursos antes de vectorizar el primero:
    // el claim inicial de 60 s no alcanza si el primer curso tarda.
    // timeout de 1 s: 3 × 1 s + 10 s queda debajo del piso de 30 s por curso.
    Duration perCourse = Duration.ofSeconds(30);
    verify(store).renew(List.of(first, second), perCourse.multipliedBy(2));
    verify(store).renew(List.of(first), perCourse);
    verify(store).renew(List.of(second), perCourse);
    // Cada curso se guarda apenas termina, mientras su claim sigue vigente.
    verify(store, times(2)).update(anyList());
  }

  @Test
  void anEmptyQueueDoesNotCallTheProvider() {
    when(store.claimBatch(2)).thenReturn(List.of());

    assertThat(service.reindexNextBatch()).isZero();
    verify(embeddings, never()).embedBatch(anyList(), any());
  }

  @Test
  void theWorkerPostponesTheBatchWhenTheProviderFails() {
    when(store.claimBatch(2)).thenReturn(List.of(new RagReindexStore.PendingChunk(UUID.randomUUID(), "x")));
    when(embeddings.embedBatch(anyList(), any())).thenThrow(new EmbeddingTimeoutException("caído"));

    assertThatCode(() -> new RagReindexWorker(service).dispatch()).doesNotThrowAnyException();
    verify(store, never()).update(anyList());
  }

  @Test
  void pendingCountsComeFromTheStore() {
    UUID doc = UUID.randomUUID();
    when(store.pendingByDocument(List.of(doc))).thenReturn(java.util.Map.of(doc, 3));

    assertThat(service.pendingByDocument(List.of(doc))).containsEntry(doc, 3);
  }
}
