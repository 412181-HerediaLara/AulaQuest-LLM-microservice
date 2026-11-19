package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagBenchmarkRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;

/** Runner de evaluación del benchmark RAG, con los colaboradores simulados. */
class RagBenchmarkServiceTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final SupportPolicy PERMISSIVE = new SupportPolicy(-1.0, 8, 1);

  private EmbeddingInvocationService embeddings;
  private VectorStorePort vectorStore;
  private SupportPolicyPort supportPolicies;
  private RagDocumentRepository documents;
  private RagBenchmarkRepository repository;
  private RagBenchmarkService service;

  @BeforeEach
  void setUp() {
    embeddings = mock(EmbeddingInvocationService.class);
    vectorStore = mock(VectorStorePort.class);
    supportPolicies = mock(SupportPolicyPort.class);
    documents = mock(RagDocumentRepository.class);
    repository = mock(RagBenchmarkRepository.class);
    service =
        new RagBenchmarkService(
            embeddings, vectorStore, supportPolicies, documents, repository, 8000L);
    when(supportPolicies.current()).thenReturn(PERMISSIVE);
    when(documents.findActiveByCourse(COHORT)).thenReturn(List.of(document()));
    when(embeddings.embedWithCourseModel(any(), any(), any()))
        .thenReturn(new EmbeddingResult(new float[] {1f, 0f}, "fake", "fake-embedding"));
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

  private static RagBenchmarkCase answerCase() {
    return new RagBenchmarkCase(
        UUID.randomUUID(), COHORT, "consulta", null, "apunte.pdf", null, false, true);
  }

  @Test
  void executesARunThatHitsTheKpi() {
    RagBenchmarkCase item = answerCase();
    UUID documentId = UUID.randomUUID();
    RagBenchmarkCase named =
        new RagBenchmarkCase(
            item.id(), COHORT, item.queryText(), documentId, null, null, false, true);
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(named));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(documentId, 1)));

    RagBenchmarkRun run = service.execute(COHORT, null);

    assertThat(run.kpiAchieved()).isTrue();
    assertThat(run.totalCases()).isEqualTo(1);
    assertThat(run.successfulCases()).isEqualTo(1);
    assertThat(run.recallAt3()).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(run.details()).hasSize(1);
    assertThat(run.details().get(0).rankFound()).isEqualTo(1);
    assertThat(run.details().get(0).success()).isTrue();
    assertThat(run.details().get(0).retrievedChunkIds()).hasSize(1);
    verify(repository).saveRun(run, null);
  }

  @Test
  void theBenchmarkAttributesTheQueryEmbeddingToThePlatformScope() {
    RagBenchmarkCase item = answerCase();
    UUID documentId = UUID.randomUUID();
    RagBenchmarkCase named =
        new RagBenchmarkCase(
            item.id(), COHORT, item.queryText(), documentId, null, null, false, true);
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(named));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(documentId, 1)));
    var seen = new java.util.concurrent.atomic.AtomicReference<AiCallAttribution>();
    when(embeddings.embedWithCourseModel(any(), any(), any()))
        .thenAnswer(
            invocation -> {
              seen.set(AiCallScope.current());
              return new EmbeddingResult(new float[] {1f, 0f}, "fake", "fake-embedding");
            });

    service.execute(COHORT, null);

    // Medición de plataforma: no descuenta de la bolsa del curso medido.
    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.PLATFORM);
    assertThat(seen.get().courseCohortId()).isNull();
  }

  private static RagBenchmarkRun persistedRun() {
    return new RagBenchmarkRun(
        UUID.randomUUID(),
        COHORT,
        OffsetDateTime.now(),
        1,
        1,
        BigDecimal.ONE,
        BigDecimal.ONE,
        BigDecimal.ZERO,
        0,
        true,
        List.of());
  }

  private void stubOneSuccessfulCase() {
    RagBenchmarkCase item = answerCase();
    UUID documentId = UUID.randomUUID();
    RagBenchmarkCase named =
        new RagBenchmarkCase(
            item.id(), COHORT, item.queryText(), documentId, null, null, false, true);
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(named));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(documentId, 1)));
  }

  @Test
  void aRepeatedIdempotencyKeyReturnsTheExistingRunWithoutRecomputing() {
    RagBenchmarkRun existing = persistedRun();
    when(repository.findRunByIdempotencyKey("key-1")).thenReturn(Optional.of(existing));

    RagBenchmarkRun result = service.execute(COHORT, null, RagModality.CON_IA, "key-1");

    assertThat(result).isSameAs(existing);
    verify(repository, never()).saveRun(any(), any());
    verify(embeddings, never()).embed(any(), any());
  }

  @Test
  void aConcurrentDuplicateKeyReturnsTheRunPersistedByTheWinner() {
    stubOneSuccessfulCase();
    RagBenchmarkRun winner = persistedRun();
    when(repository.findRunByIdempotencyKey("key-2"))
        .thenReturn(Optional.empty())
        .thenReturn(Optional.of(winner));
    doThrow(new DuplicateKeyException("clave en uso")).when(repository).saveRun(any(), eq("key-2"));

    RagBenchmarkRun result = service.execute(COHORT, null, RagModality.CON_IA, "key-2");

    assertThat(result).isSameAs(winner);
  }

  @Test
  void anOverlongIdempotencyKeyIsRejectedBeforeRunning() {
    String tooLong = "k".repeat(201);

    assertThatThrownBy(() -> service.execute(COHORT, null, RagModality.CON_IA, tooLong))
        .satisfies(error -> assertThat(CodedAssertions.assertCoded(
                error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY).errors())
            .containsExactly(Map.of(
                "field", "idempotencyKey", "code", "VALIDATION_TOO_LONG",
                "params", Map.of("max", 200))))
        .hasMessageContaining("Idempotency-Key");
    verify(repository, never()).saveRun(any(), any());
  }

  @Test
  void reportsADegradedIndexWithTheKpiUnachieved() {
    List<RagBenchmarkCase> active = new ArrayList<>();
    UUID documentId = UUID.randomUUID();
    for (int i = 0; i < 10; i++) {
      active.add(
          new RagBenchmarkCase(
              UUID.randomUUID(), COHORT, "consulta " + i, documentId, null, null, false, true));
    }
    when(repository.findActiveCases(COHORT)).thenReturn(active);
    AtomicInteger calls = new AtomicInteger();
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenAnswer(
            invocation ->
                calls.getAndIncrement() < 7
                    ? List.of(chunkAt(documentId, 1))
                    : List.of());

    RagBenchmarkRun run = service.execute(COHORT, null);

    assertThat(run.recallAt3()).isEqualByComparingTo(new BigDecimal("0.7000"));
    assertThat(run.kpiAchieved()).isFalse();
    assertThat(run.successfulCases()).isEqualTo(7);
  }

  @Test
  void abortsTheRunOnACrossCohortChunk() {
    List<RagBenchmarkCase> active = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      active.add(answerCase());
    }
    when(repository.findActiveCases(COHORT)).thenReturn(active);
    DocumentChunk foreign =
        DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "ajeno.pdf", 1, 0, "ajeno")
            .conSimilitud(0.9);
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(foreign));

    RagBenchmarkRun run = service.execute(COHORT, null);

    assertThat(run.crossCohortViolations()).isEqualTo(1);
    assertThat(run.kpiAchieved()).isFalse();
    assertThat(run.totalCases()).isEqualTo(1);
    assertThat(run.details()).hasSize(1);
    assertThat(run.details().get(0).crossCohortViolation()).isTrue();
  }

  @Test
  void anAbstentionCaseSucceedsWhenThereIsNoEvidence() {
    RagBenchmarkCase item =
        new RagBenchmarkCase(
            UUID.randomUUID(), COHORT, "pregunta capciosa", null, null, null, true, true);
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(item));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt())).thenReturn(List.of());

    RagBenchmarkRun run = service.execute(COHORT, null);

    assertThat(run.details().get(0).abstained()).isTrue();
    assertThat(run.details().get(0).success()).isTrue();
  }

  @Test
  void anAbstentionCaseFailsWhenTheMaterialAnswers() {
    RagBenchmarkCase item =
        new RagBenchmarkCase(
            UUID.randomUUID(), COHORT, "pregunta capciosa", null, null, null, true, true);
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(item));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(UUID.randomUUID(), 1)));

    RagBenchmarkRun run = service.execute(COHORT, null);

    assertThat(run.details().get(0).abstained()).isFalse();
    assertThat(run.details().get(0).success()).isFalse();
  }

  @Test
  void usesThePolicyProvidedForTheRun() {
    RagBenchmarkCase item = answerCase();
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(item));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(UUID.randomUUID(), 1)));

    // minChunks = 2 con un solo fragmento => abstención.
    RagBenchmarkRun run = service.execute(COHORT, new SupportPolicy(-1.0, 8, 2));

    assertThat(run.details().get(0).abstained()).isTrue();
    assertThat(run.details().get(0).success()).isFalse();
  }

  @Test
  void withoutActiveDocumentsTheRunIsRejectedBeforeEvaluating() {
    RagBenchmarkCase answer = answerCase();
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(answer));
    when(documents.findActiveByCourse(COHORT)).thenReturn(List.of());

    assertThatThrownBy(() -> service.execute(COHORT, null))
        .isInstanceOf(RagBenchmarkService.NoActiveDocumentsException.class)
        .hasMessageContaining("documentos activos disponibles")
        .hasMessageContaining("ventana de disponibilidad");
    verify(repository, never()).saveRun(any(), any());
  }

  @Test
  void anEmbeddingFailureAbortsTheRun() {
    RagBenchmarkCase answer = answerCase();
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(answer));
    when(embeddings.embedWithCourseModel(any(), any(), any())).thenThrow(new InvalidEmbeddingException("boom"));

    assertThatThrownBy(() -> service.execute(COHORT, null))
        .isInstanceOf(RagBenchmarkService.BenchmarkEmbeddingException.class)
        .hasMessageContaining("embeddings");
  }

  @Test
  void anEmbeddingModelThatCannotAnswerAbortsTheRunLikeAnyOtherEmbeddingFailure() {
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(answerCase()));
    when(embeddings.embedWithCourseModel(any(), any(), any()))
        .thenThrow(new ModelUnavailableException("La credencial del deployment no está activa"));

    assertThatThrownBy(() -> service.execute(COHORT, null))
        .isInstanceOf(RagBenchmarkService.BenchmarkEmbeddingException.class)
        .hasMessageContaining("embeddings");
  }

  // El benchmark mide la plataforma: sus embeddings no descuentan de la bolsa del curso medido.
  @Test
  void theQueryEmbeddingIsAttributedToThePlatformWithoutACourse() {
    var seen = new AtomicReference<AiCallAttribution>();
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(answerCase()));
    when(embeddings.embedWithCourseModel(any(), any(), any()))
        .thenAnswer(
            invocation -> {
              seen.set(AiCallScope.current());
              throw new InvalidEmbeddingException("boom");
            });

    assertThatThrownBy(() -> service.execute(COHORT, null))
        .isInstanceOf(RagBenchmarkService.BenchmarkEmbeddingException.class);

    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.PLATFORM);
    assertThat(seen.get().courseCohortId()).isNull();
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void rejectsANullCohort() {
    assertThatThrownBy(() -> service.execute(null, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("courseCohortId");
  }

  @Test
  void failsTheRunWhenThereAreNoActiveCases() {
    when(repository.findActiveCases(COHORT)).thenReturn(List.of());
    assertThatThrownBy(() -> service.execute(COHORT, null))
        .isInstanceOf(RagBenchmarkService.NoBenchmarkCasesException.class)
        .hasMessageContaining("casos de prueba activos");
  }

  @Test
  void createsCasesAndFindsRuns() {
    RagBenchmarkCase item = answerCase();
    when(repository.saveCase(item)).thenReturn(item);
    assertThat(service.createCase(item)).isSameAs(item);

    RagBenchmarkRun run =
        new RagBenchmarkRun(
            UUID.randomUUID(),
            COHORT,
            OffsetDateTime.now(),
            0,
            0,
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            0,
            false,
            List.of());
    when(repository.findRunById(run.id())).thenReturn(Optional.of(run));
    assertThat(service.find(run.id())).isSameAs(run);
  }

  @Test
  void findThrowsWhenTheRunDoesNotExist() {
    UUID missing = UUID.randomUUID();
    when(repository.findRunById(missing)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.find(missing))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  private static RagDocument version(UUID id, String contentId, int number, boolean active) {
    return new RagDocument(
        new RagDocument.Identity(id, COHORT, OffsetDateTime.now()),
        new RagDocument.Metadata("apunte.pdf", 10, 1, 1, "preview", "PDF", number, contentId),
        new RagDocument.Lifecycle(active));
  }

  private static RagBenchmarkCase expecting(UUID documentId) {
    return new RagBenchmarkCase(
        UUID.randomUUID(), COHORT, "consulta", documentId, null, null, false, true);
  }

  /** #3980: un caso cargado contra la versión 1 sigue acertando cuando se activa la 2. */
  @Test
  void aCaseForAnOlderVersionHitsTheActiveVersionOfTheSameMaterial() {
    UUID v1 = UUID.randomUUID();
    UUID v2 = UUID.randomUUID();
    when(documents.findActiveByCourse(COHORT)).thenReturn(List.of(version(v2, "mat-1", 2, true)));
    when(documents.findById(v1)).thenReturn(Optional.of(version(v1, "mat-1", 1, false)));
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(expecting(v1)));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(v2, 1)));

    RagBenchmarkRun run = service.execute(COHORT, null);

    assertThat(run.details().get(0).rankFound()).isEqualTo(1);
    assertThat(run.recallAt3()).isEqualByComparingTo(BigDecimal.ONE);
  }

  /** El equivalente por versión se busca solo dentro del mismo material. */
  @Test
  void anActiveDocumentOfAnotherMaterialDoesNotCountAsTheExpectedOne() {
    UUID v1 = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    when(documents.findActiveByCourse(COHORT))
        .thenReturn(List.of(version(other, "mat-2", 1, true)));
    when(documents.findById(v1)).thenReturn(Optional.of(version(v1, "mat-1", 1, false)));
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(expecting(v1)));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(other, 1)));

    RagBenchmarkRun run = service.execute(COHORT, null);

    assertThat(run.details().get(0).rankFound()).isZero();
    assertThat(run.kpiAchieved()).isFalse();
  }

  /** Si el caso apunta a la versión activa no hace falta resolver el material. */
  @Test
  void aCaseForTheActiveVersionDoesNotLookUpTheMaterial() {
    UUID active = UUID.randomUUID();
    when(documents.findActiveByCourse(COHORT))
        .thenReturn(List.of(version(active, "mat-1", 2, true)));
    when(repository.findActiveCases(COHORT)).thenReturn(List.of(expecting(active)));
    when(vectorStore.searchTopK(eq(COHORT), anyList(), any(), anyInt()))
        .thenReturn(List.of(chunkAt(active, 1)));

    assertThat(service.execute(COHORT, null).details().get(0).rankFound()).isEqualTo(1);
    verify(documents, never()).findById(any());
  }
}
