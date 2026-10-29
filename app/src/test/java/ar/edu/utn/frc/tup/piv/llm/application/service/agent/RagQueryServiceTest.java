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
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.OffsetDateTime;
import java.util.List;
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
    verify(vectorStore).searchTopK(eq(cohort), eq(List.of(docId)), any(), eq(3));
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
  void effectiveMinScoreReadsFromPolicyPortWhenAvailable() {
    var documents = mock(RagDocumentRepository.class);
    var vectorStore = mock(VectorStorePort.class);
    var policyPort = mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort.class);
    when(policyPort.current()).thenReturn(new ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy(0.818, 5, 2));

    var service = new RagQueryService(
        documents, embeddingsReturning768(), vectorStore, 8000L, 0.30, null, policyPort);

    assertThat(service.effectiveMinScore()).isEqualTo(0.818);
  }

  @Test
  void effectiveMinScoreFallsBackToConfiguredDefaultOnError() {
    var documents = mock(RagDocumentRepository.class);
    var vectorStore = mock(VectorStorePort.class);
    var policyPort = mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort.class);
    when(policyPort.current()).thenThrow(new IllegalStateException("BD caída"));

    var service = new RagQueryService(
        documents, embeddingsReturning768(), vectorStore, 8000L, 0.30, null, policyPort);

    assertThat(service.effectiveMinScore()).isEqualTo(0.30);
  }

  @Test
  void constructorOverloadsAndRetrieveWithExclusionsCovered() {
    var documents = mock(RagDocumentRepository.class);
    var vectorStore = mock(VectorStorePort.class);
    var guard = mock(ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard.class);
    when(guard.allows(cohort)).thenReturn(true);
    UUID docId = UUID.randomUUID();
    UUID suspectId = UUID.randomUUID();

    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDocument(docId)));

    var s1 = new RagQueryService(documents, embeddingsReturning768(), vectorStore, 5000L, 0.40, guard);
    assertThat(s1.effectiveMinScore()).isEqualTo(0.40);

    var s2 = new RagQueryService(documents, embeddingsReturning768(), vectorStore, 5000L, 0.45);
    assertThat(s2.effectiveMinScore()).isEqualTo(0.45);

    DocumentChunk chunk = DocumentChunk.nuevo(
            cohort, docId, "doc.pdf", 1, 0, "contenido relevante")
        .conSimilitud(0.85);

    when(vectorStore.searchTopKExcludingSuspects(eq(cohort), eq(List.of(docId)), any(), eq(5)))
        .thenReturn(List.of(chunk));

    List<DocumentChunk> results = s1.retrieveCohortContext(
        cohort, "pregunta", 5, true, java.util.Set.of(docId));
    assertThat(results).hasSize(1);
  }
}
