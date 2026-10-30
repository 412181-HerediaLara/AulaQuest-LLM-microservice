package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * #675 — recuperación de contexto de la cohorte para el agente de menciones: solo documentos
 * activos de esa cohorte, con el filtro empujado hasta la consulta.
 */
class RagQueryServiceTest {

  private final UUID cohort = UUID.randomUUID();

  private RagDocument activeDocument(UUID id) {
    return new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("material.pdf", 1000, 10, 5, "preview"),
        new RagDocument.Lifecycle(true));
  }

  private EmbeddingInvocationService embeddingsReturning768() {
    var embeddings = mock(EmbeddingInvocationService.class);
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    return embeddings;
  }

  @Test
  void cohortRetrievalPreservesItsCallerButNeverLeaksAStudentFromAnotherCohort() {
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(UUID.randomUUID())));
    var embeddings = embeddingsReturning768();
    var seen = new AtomicReference<AiCallAttribution>();
    when(embeddings.embed(anyString(), any())).thenAnswer(call -> {
      seen.set(AiCallScope.current());
      return new EmbeddingResult(new float[768], "fake", "synthetic-embedding");
    });
    var service = new RagQueryService(documents, embeddings, mock(VectorStorePort.class));
    var tutor = new AiCallAttribution(AiCallDomain.TUTOR, cohort, UUID.randomUUID());
    AiCallScope.with(tutor, () -> service.retrieveCohortContext(cohort, "synthetic", 3, false));
    assertThat(seen.get()).isEqualTo(tutor);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
    var unrelated = new AiCallAttribution(AiCallDomain.TUTOR, UUID.randomUUID(), UUID.randomUUID());
    AiCallScope.with(unrelated, () -> service.retrieveCohortContext(cohort, "synthetic", 3, false));
    assertThat(seen.get()).isEqualTo(new AiCallAttribution(AiCallDomain.AGENT, cohort, null));
    service.retrieveCohortContext(cohort, "synthetic", 3, false);
    assertThat(seen.get()).isEqualTo(new AiCallAttribution(AiCallDomain.AGENT, cohort, null));
  }

  @Test
  void queriesOnlyTheActiveDocumentsOfTheCohortAndPushesTheCohortIntoTheSearch() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), docId),
                    new DocumentChunk.Location("material.pdf", 3, 0),
                    new DocumentChunk.Content("fragmento relevante", 0.91))));

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);
    List<DocumentChunk> chunks =
        service.queryCohortContext(cohort, "requerimientos del producto", 3);

    assertThat(chunks).hasSize(1);
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(docId)), any(), eq(candidates(3)));
  }

  private static int candidates(int targetK) {
    return Math.min(
        RagQueryService.MAX_RERANK_CANDIDATES,
        Math.max(targetK, targetK * RagQueryService.RERANK_OVERFETCH_FACTOR));
  }

  @Test
  void aCohortWithoutActiveDocumentsNeverReachesTheSearch() {
    var documents = mock(RagDocumentRepository.class);
    // Una cohorte cuyas fuentes fueron todas retiradas (#672) queda sin documentos activos.
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of());
    var vectorStore = mock(VectorStorePort.class);

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);

    assertThat(service.queryCohortContext(cohort, "requerimientos del producto", 3)).isEmpty();
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void chunksBelowTheSufficiencyThresholdAreDiscarded() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), docId),
                    new DocumentChunk.Location("material.pdf", 3, 0),
                    new DocumentChunk.Content("apenas relacionado", 0.10))));

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);

    assertThat(service.queryCohortContext(cohort, "requerimientos del producto", 3)).isEmpty();
  }

  @Test
  void anAbsentCohortOrEmptyQuestionIsAnEmptyResultWithoutTouchingAnyDependency() {
    var documents = mock(RagDocumentRepository.class);
    var vectorStore = mock(VectorStorePort.class);
    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);

    assertThat(service.queryCohortContext(null, "una pregunta", 3)).isEmpty();
    assertThat(service.queryCohortContext(cohort, "   ", 3)).isEmpty();
    verify(documents, never()).findActiveByCourse(any());
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void withUnitOrderCallsSearchTopKUpToUnitWithGivenCapAndSuspectFlag() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);
    when(vectorStore.searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.of(
                    new DocumentChunk.Identity(UUID.randomUUID(), UUID.randomUUID(), docId),
                    new DocumentChunk.Location("material.pdf", 3, 0),
                    new DocumentChunk.Content("fragmento relevante", 0.91))));

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);

    List<DocumentChunk> chunksWithSuspect =
        service.retrieveCohortContextUpToUnit(cohort, "pregunta", 3, true, 2);
    assertThat(chunksWithSuspect).hasSize(1);
    verify(vectorStore).searchTopKUpToUnit(eq(cohort), eq(List.of(docId)), any(), eq(3), eq(true), eq(2));
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
    verify(vectorStore, never()).searchTopKExcludingSuspects(any(), any(), any(), anyInt());

    List<DocumentChunk> chunksWithoutSuspect =
        service.retrieveCohortContextUpToUnit(cohort, "pregunta", 3, false, 2);
    assertThat(chunksWithoutSuspect).hasSize(1);
    verify(vectorStore).searchTopKUpToUnit(eq(cohort), eq(List.of(docId)), any(), eq(3), eq(false), eq(2));
  }

  @Test
  void withNullUnitOrderDelegatesToFourArgumentRetrieval() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(List.of());
    when(vectorStore.searchTopKExcludingSuspects(any(), any(), any(), anyInt())).thenReturn(List.of());

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);

    service.retrieveCohortContextUpToUnit(cohort, "pregunta", 3, false, null);
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(docId)), any(), eq(3));

    service.retrieveCohortContextUpToUnit(cohort, "pregunta", 3, true, null);
    verify(vectorStore).searchTopKExcludingSuspects(eq(cohort), eq(List.of(docId)), any(), eq(3));

    verify(vectorStore, never())
        .searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt());
  }

  @Test
  void guardsReturnEmptyWithoutTouchingSearchEvenWithUnitOrder() {
    var documents = mock(RagDocumentRepository.class);
    var vectorStore = mock(VectorStorePort.class);
    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);

    assertThat(service.retrieveCohortContextUpToUnit(null, "pregunta", 3, false, 2)).isEmpty();
    assertThat(service.retrieveCohortContextUpToUnit(cohort, null, 3, false, 2)).isEmpty();
    assertThat(service.retrieveCohortContextUpToUnit(cohort, "   ", 3, false, 2)).isEmpty();
    assertThat(service.retrieveCohortContextUpToUnit(cohort, "pregunta", 0, false, 2)).isEmpty();

    // Cohorte sin documentos activos
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of());
    assertThat(service.retrieveCohortContextUpToUnit(cohort, "pregunta", 3, false, 2)).isEmpty();

    verify(vectorStore, never())
        .searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt());
    verify(vectorStore, never()).searchTopK(any(), any(), any(), anyInt());
  }

  @Test
  void rankedContextOverfetchesThenKeepsOnlyThePolicyTopK() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);
    List<DocumentChunk> candidates = List.of(
        DocumentChunk.nuevo(cohort, docId, "doc.pdf", 1, 0, "pila LIFO").conSimilitud(0.91),
        DocumentChunk.nuevo(cohort, docId, "doc.pdf", 2, 0, "cola FIFO").conSimilitud(0.88),
        DocumentChunk.nuevo(cohort, docId, "doc.pdf", 3, 0, "árbol AVL").conSimilitud(0.40),
        DocumentChunk.nuevo(cohort, docId, "doc.pdf", 4, 0, "grafo dirigido").conSimilitud(0.35),
        DocumentChunk.nuevo(cohort, docId, "doc.pdf", 5, 0, "hash map").conSimilitud(0.30),
        DocumentChunk.nuevo(cohort, docId, "doc.pdf", 6, 0, "lista enlazada").conSimilitud(0.20));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(candidates);

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);
    var policy = new SupportPolicy(0.5, 2, 1);

    List<DocumentChunk> selected =
        service.rankedCohortContext(cohort, "pila", policy, false, null);

    assertThat(selected).hasSize(2);
    assertThat(selected).allSatisfy(chunk -> assertThat(chunk.similarityScore()).isGreaterThanOrEqualTo(0.5));
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(docId)), any(), eq(candidates(2)));
  }

  @Test
  void aChunkWithBetterLexicalCoverageOutranksAHigherSimilarityOne() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);
    DocumentChunk lexical = DocumentChunk.nuevo(
        cohort, docId, "doc.pdf", 1, 0, "pila LIFO apilar desapilar").conSimilitud(0.90);
    DocumentChunk higherSimilarity = DocumentChunk.nuevo(
        cohort, docId, "doc.pdf", 2, 0, "contenido ajeno a la consulta").conSimilitud(0.95);
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(higherSimilarity, lexical));

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);
    var policy = new SupportPolicy(0.5, 1, 1);

    List<DocumentChunk> selected =
        service.rankedCohortContext(cohort, "pila LIFO apilar desapilar", policy, false, null);

    assertThat(selected).containsExactly(lexical);
    assertThat(selected.get(0).similarityScore()).isEqualTo(0.90);
  }

  @Test
  void rankedCohortContextDiscardsCoverAndTableOfContentsCandidates() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);

    DocumentChunk cover = DocumentChunk.nuevo(
        cohort, docId, "doc.pdf", 1, 0,
        "Universidad Tecnológica Nacional\nFacultad Regional Córdoba\nCátedra de Algoritmos\nAño 2024")
        .conSimilitud(0.98);
    DocumentChunk toc = DocumentChunk.nuevo(
        cohort, docId, "doc.pdf", 2, 0,
        "Índice General\n1. Algoritmos y Pilas ......... 3\n2. Estructuras Dinámicas ......... 15")
        .conSimilitud(0.95);
    DocumentChunk pedagogical = DocumentChunk.nuevo(
        cohort, docId, "doc.pdf", 3, 0,
        "Una pila LIFO es una estructura donde el último elemento en entrar es el primero en salir.")
        .conSimilitud(0.85);

    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(cover, toc, pedagogical));

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);
    var policy = new SupportPolicy(0.5, 3, 1);

    List<DocumentChunk> selected =
        service.rankedCohortContext(cohort, "algoritmos pila", policy, false, null);

    assertThat(selected).containsExactly(pedagogical);
  }

  @Test
  void rankedContextWithUnitOrderUsesTheSameOverfetch() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);
    when(vectorStore.searchTopKUpToUnit(any(), any(), any(), anyInt(), anyBoolean(), anyInt()))
        .thenReturn(List.of());

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);
    var policy = new SupportPolicy(0.7, 3, 2);

    assertThat(service.rankedCohortContextUpToUnit(cohort, "pregunta", policy, true, 2)).isEmpty();
    verify(vectorStore)
        .searchTopKUpToUnit(eq(cohort), eq(List.of(docId)), any(), eq(candidates(3)), eq(true), eq(2));
  }

  @Test
  void constructorOverloadsKeepTheConfiguredThreshold() {
    var documents = mock(RagDocumentRepository.class);
    var vectorStore = mock(VectorStorePort.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of());
    when(vectorStore.searchTopK(any(), any(), any(), anyInt())).thenReturn(List.of());

    var withFiveArgs = new RagQueryService(
        documents, embeddingsReturning768(), vectorStore, 5000L, 0.45);
    assertThat(withFiveArgs.queryCohortContext(cohort, "pregunta", 3)).isEmpty();

    var withThreeArgs = new RagQueryService(
        documents, embeddingsReturning768(), vectorStore);
    assertThat(withThreeArgs.queryCohortContext(cohort, "pregunta", 3)).isEmpty();
  }

  @Test
  void rankedCohortContextReturnsEmptyWhenAllCandidatesAreStructuralNoise() {
    UUID docId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));
    var vectorStore = mock(VectorStorePort.class);

    DocumentChunk cover = DocumentChunk.nuevo(
        cohort, docId, "doc.pdf", 1, 0,
        "Universidad Tecnológica Nacional\nFacultad Regional Córdoba\nCátedra de Algoritmos\nAño 2024")
        .conSimilitud(0.98);

    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(cover));

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);
    var policy = new SupportPolicy(0.5, 3, 1);

    List<DocumentChunk> selected =
        service.rankedCohortContext(cohort, "algoritmos pila", policy, false, null);

    assertThat(selected).isEmpty();
  }

  @Test
  void retrieveCohortContextWithAllowedDocumentsFiltersUnauthorizedChunks() {
    UUID allowedDocId = UUID.randomUUID();
    UUID forbiddenDocId = UUID.randomUUID();
    var documents = mock(RagDocumentRepository.class);
    when(documents.findActiveByCourse(cohort))
        .thenReturn(List.of(activeDocument(allowedDocId), activeDocument(forbiddenDocId)));
    var vectorStore = mock(VectorStorePort.class);

    DocumentChunk allowedChunk = DocumentChunk.nuevo(
        cohort, allowedDocId, "a.pdf", 2, 0, "contenido autorizado");

    when(vectorStore.searchTopK(eq(cohort), eq(List.of(allowedDocId)), any(), anyInt()))
        .thenReturn(List.of(allowedChunk));

    var service = new RagQueryService(documents, embeddingsReturning768(), vectorStore);

    List<DocumentChunk> result = service.retrieveCohortContext(
        cohort, "pregunta", 3, false, Set.of(allowedDocId));

    assertThat(result).containsExactly(allowedChunk);
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(allowedDocId)), any(), eq(3));
  }
}
