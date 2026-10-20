package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * AC-7: RAG consulta sin IA: contexto vacío sin embedder; AI_ENABLED opera normal.
 */
class RagQueryServiceAiDisabledTest {

  private final UUID cohort = UUID.randomUUID();
  private final UUID docId = UUID.randomUUID();

  private RagActiveDocumentQueryPort documents;
  private EmbeddingInvocationService embeddings;
  private VectorStorePort vectorStore;

  @BeforeEach
  void setUp() {
    documents = mock(RagActiveDocumentQueryPort.class);
    embeddings = mock(EmbeddingInvocationService.class);
    vectorStore = mock(VectorStorePort.class);

    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), docId),
                    new DocumentChunk.Location("material.pdf", 1, 0),
                    new DocumentChunk.Content("contenido relevante", 0.85))));
    when(vectorStore.searchTopKExcludingSuspects(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), docId),
                    new DocumentChunk.Location("material.pdf", 1, 0),
                    new DocumentChunk.Content("contenido relevante", 0.85))));
  }

  private RagDocument activeDocument(UUID id) {
    return new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("material.pdf", 1000, 10, 5, "preview"),
        new RagDocument.Lifecycle(true));
  }

  @Test
  void retrieveCohortContextDevuelveVacioSinEmbedderConNoAi() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    RagQueryService service =
        new RagQueryService(documents, embeddings, vectorStore, 8000L, 0.30, guard);

    List<DocumentChunk> chunks = service.retrieveCohortContext(cohort, "pregunta", 4, false);

    assertThat(chunks).isEmpty();
    verify(embeddings, never()).embed(anyString(), any());
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
    verify(documents, never()).findActiveByCourse(any());
  }

  @Test
  void retrieveCohortContextDevuelveVacioSinEmbedderConUnknown() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.UNKNOWN);
    RagQueryService service =
        new RagQueryService(documents, embeddings, vectorStore, 8000L, 0.30, guard);

    List<DocumentChunk> chunks = service.retrieveCohortContext(cohort, "pregunta", 4, false);

    assertThat(chunks).isEmpty();
    verify(embeddings, never()).embed(anyString(), any());
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
    verify(documents, never()).findActiveByCourse(any());
  }

  @Test
  void retrieveCohortContextRecuperaNormalmenteConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);
    RagQueryService service =
        new RagQueryService(documents, embeddings, vectorStore, 8000L, 0.30, guard);

    List<DocumentChunk> chunks = service.retrieveCohortContext(cohort, "pregunta", 4, false);

    assertThat(chunks).hasSize(1);
    verify(embeddings).embed(eq("pregunta"), any());
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(docId)), any(), eq(4));
  }

  @Test
  void queryCohortContextDevuelveVacioSinEmbedderConNoAi() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    RagQueryService service =
        new RagQueryService(documents, embeddings, vectorStore, 8000L, 0.30, guard);

    List<DocumentChunk> chunks = service.queryCohortContext(cohort, "pregunta", 4);

    assertThat(chunks).isEmpty();
    verify(embeddings, never()).embed(anyString(), any());
  }

  @Test
  void queryCohortContextDevuelveVacioSinEmbedderConUnknown() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.UNKNOWN);
    RagQueryService service =
        new RagQueryService(documents, embeddings, vectorStore, 8000L, 0.30, guard);

    List<DocumentChunk> chunks = service.queryCohortContext(cohort, "pregunta", 4);

    assertThat(chunks).isEmpty();
    verify(embeddings, never()).embed(anyString(), any());
  }

  @Test
  void queryCohortContextRecuperaNormalmenteConAiEnabled() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);
    RagQueryService service =
        new RagQueryService(documents, embeddings, vectorStore, 8000L, 0.30, guard);

    List<DocumentChunk> chunks = service.queryCohortContext(cohort, "pregunta", 4);

    assertThat(chunks).hasSize(1);
    verify(embeddings).embed(eq("pregunta"), any());
  }
}
