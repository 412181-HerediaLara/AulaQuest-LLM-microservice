package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** SDD 23: además del top global, los mejores de cada documento elegido, con
 * un solo embedding de la pregunta. */
class RagQueryServiceBalancedTest {
  private final UUID cohort = UUID.randomUUID();
  private final UUID dominant = UUID.randomUUID();
  private final UUID leftOut = UUID.randomUUID();
  private final UUID notChosen = UUID.randomUUID();

  private RagActiveDocumentQueryPort documents;
  private EmbeddingInvocationService embeddings;
  private VectorStorePort vectorStore;
  private RagQueryService service;

  @BeforeEach
  void setUp() {
    documents = mock(RagActiveDocumentQueryPort.class);
    embeddings = mock(EmbeddingInvocationService.class);
    vectorStore = mock(VectorStorePort.class);
    service = new RagQueryService(documents, embeddings, vectorStore, 8000L, 0.30);
    when(documents.findActiveByCourse(cohort))
        .thenReturn(List.of(active(dominant), active(leftOut), active(notChosen)));
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[] {0.1f}, "fake", "fake-embedding"));
  }

  private RagDocument active(UUID id) {
    return new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(id + ".pdf", 1000, 10, 5, "preview"),
        new RagDocument.Lifecycle(true));
  }

  private DocumentChunk chunk(UUID documentId, double score) {
    return DocumentChunk.of(
        new DocumentChunk.Identity(UUID.randomUUID(), cohort, documentId),
        new DocumentChunk.Location(documentId + ".pdf", 1, 0),
        new DocumentChunk.Content("contenido", score));
  }

  @Test
  void itAddsTheBestOfEachChosenDocumentWithoutRepeatingAndEmbedsOnce() {
    DocumentChunk top = chunk(dominant, 0.9);
    DocumentChunk second = chunk(dominant, 0.88);
    DocumentChunk fromLeftOut = chunk(leftOut, 0.7);
    List<UUID> chosen = List.of(dominant, leftOut);
    when(vectorStore.searchTopKExcludingSuspects(eq(cohort), any(), any(), anyInt()))
        .thenAnswer(inv -> {
          List<UUID> docs = inv.getArgument(1);
          if (docs.size() > 1) {
            return List.of(top, second);
          }
          return docs.get(0).equals(dominant) ? List.of(top) : List.of(fromLeftOut);
        });

    List<DocumentChunk> result = service.retrieveCohortContextBalanced(
        new RagQueryService.BalancedQuery(cohort, "pregunta", 12, 6, true, Set.copyOf(chosen)));

    assertThat(result).containsExactly(top, second, fromLeftOut);
    verify(embeddings, times(1)).embed(eq("pregunta"), any());
    verify(vectorStore).searchTopKExcludingSuspects(eq(cohort), eq(List.of(dominant)), any(), eq(6));
    verify(vectorStore).searchTopKExcludingSuspects(eq(cohort), eq(List.of(leftOut)), any(), eq(6));
    verify(vectorStore, never()).searchTopKExcludingSuspects(eq(cohort), eq(List.of(notChosen)), any(), anyInt());
  }

  @Test
  void withASingleDocumentOnlyTheGlobalSearchRuns() {
    when(vectorStore.searchTopK(eq(cohort), any(), any(), anyInt())).thenReturn(List.of(chunk(dominant, 0.9)));

    List<DocumentChunk> result = service.retrieveCohortContextBalanced(
        new RagQueryService.BalancedQuery(cohort, "pregunta", 12, 6, false, Set.of(dominant)));

    assertThat(result).hasSize(1);
    verify(vectorStore, times(1)).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void withoutPerDocumentCandidatesItIsTheGlobalSearch() {
    when(vectorStore.searchTopK(eq(cohort), any(), any(), anyInt())).thenReturn(null);

    List<DocumentChunk> result = service.retrieveCohortContextBalanced(
        new RagQueryService.BalancedQuery(cohort, "pregunta", 12, 0, false, Set.of(dominant, leftOut)));

    assertThat(result).isEmpty();
    verify(vectorStore, times(1)).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void withNothingToSearchItDoesNotEmbed() {
    assertThat(service.retrieveCohortContextBalanced(
        new RagQueryService.BalancedQuery(cohort, " ", 12, 6, true, Set.of(dominant)))).isEmpty();
    assertThat(service.retrieveCohortContextBalanced(
        new RagQueryService.BalancedQuery(cohort, "pregunta", 12, 6, true, Set.of(UUID.randomUUID()))))
        .isEmpty();
    verify(embeddings, never()).embed(anyString(), any());
  }

  @Test
  void aFailedEmbeddingLeavesNoContext() {
    when(embeddings.embed(anyString(), any())).thenThrow(new IllegalStateException("caído"));

    assertThat(service.retrieveCohortContextBalanced(
        new RagQueryService.BalancedQuery(cohort, "pregunta", 12, 6, true, Set.of(dominant, leftOut))))
        .isEmpty();
    verify(vectorStore, never()).searchTopKExcludingSuspects(any(), any(), any(), anyInt());
  }
}
