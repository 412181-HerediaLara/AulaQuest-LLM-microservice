package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** LLM-EP09-H10 (T13): paridad del benchmark entre los modos CON IA y SIN IA.
 * El mismo set de recuperación se corre en ambos modos y produce una corrida
 * válida; el modo SIN IA no vectoriza la consulta. */
class RagBenchmarkServiceParityTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final SupportPolicy PERMISSIVE = new SupportPolicy(-1.0, 8, 1);

  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final LexicalSearchPort lexicalSearch = mock(LexicalSearchPort.class);
  private final RagBenchmarkDocumentQueryPort documents = mock(RagBenchmarkDocumentQueryPort.class);
  private final RagBenchmarkPort repository = mock(RagBenchmarkPort.class);
  private RagBenchmarkService service;

  @BeforeEach
  void setUp() {
    service =
        new RagBenchmarkService(
            new RagBenchmarkService.Retrieval(
                embeddings, vectorStore, lexicalSearch, (SupportPolicyPort) () -> PERMISSIVE,
                Duration.ofMillis(8000)),
            documents,
            repository);
    when(documents.findActiveByCourse(COHORT)).thenReturn(List.of(document()));
  }

  private static RagDocument document() {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), COHORT, OffsetDateTime.now()),
        new RagDocument.Metadata("apunte.pdf", 10, 1, 1, "preview"),
        new RagDocument.Lifecycle(true));
  }

  private static DocumentChunk chunkAt(UUID documentId, int page) {
    return DocumentChunk.nuevo(COHORT, documentId, "apunte.pdf", page, 0, "fragmento")
        .conSimilitud(0.9);
  }

  private static RagBenchmarkCase expecting(UUID documentId) {
    return new RagBenchmarkCase(
        UUID.randomUUID(), COHORT, "consulta", documentId, null, null, false, true);
  }

  @Test
  void conIaModeEmbedsAndSearchesTheVectorStore() {
    UUID documentId = UUID.randomUUID();
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(expecting(documentId)));
    when(embeddings.embedWithCourseModel(any(), any(), any()))
        .thenReturn(new EmbeddingResult(new float[] {1f, 0f}, "fake", "m"));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(documentId, 1)));

    RagBenchmarkRun run = service.execute(COHORT, null, RagModality.CON_IA);

    assertThat(run.successfulCases()).isEqualTo(1);
    assertThat(run.crossCohortViolations()).isZero();
    verify(embeddings).embedWithCourseModel(any(), any(), any());
    verify(vectorStore).searchTopK(eq(COHORT), anyList(), any(), anyInt());
    verify(lexicalSearch, never()).searchTopK(any(), anyList(), any(), anyInt());
  }

  @Test
  void sinIaModeSearchesLexicallyWithoutEmbedding() {
    UUID documentId = UUID.randomUUID();
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(expecting(documentId)));
    when(lexicalSearch.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(documentId, 1)));

    RagBenchmarkRun run = service.execute(COHORT, null, RagModality.SIN_IA);

    assertThat(run.successfulCases()).isEqualTo(1);
    assertThat(run.crossCohortViolations()).isZero();
    verify(lexicalSearch).searchTopK(eq(COHORT), anyList(), any(), anyInt());
    verifyNoInteractions(embeddings);
    verify(vectorStore, never()).searchTopK(any(), anyList(), any(), anyInt());
  }

  @Test
  void bothModesProduceTheSameRecallOverTheSameCaseSet() {
    UUID documentId = UUID.randomUUID();
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(expecting(documentId)));
    when(embeddings.embedWithCourseModel(any(), any(), any()))
        .thenReturn(new EmbeddingResult(new float[] {1f, 0f}, "fake", "m"));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(documentId, 1)));
    when(lexicalSearch.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(documentId, 1)));

    RagBenchmarkRun conIa = service.execute(COHORT, null, RagModality.CON_IA);
    RagBenchmarkRun sinIa = service.execute(COHORT, null, RagModality.SIN_IA);

    assertThat(conIa.totalCases()).isEqualTo(sinIa.totalCases());
    assertThat(conIa.recallAt3()).isEqualByComparingTo(sinIa.recallAt3());
    assertThat(sinIa.kpiAchieved()).isTrue();
  }
}
