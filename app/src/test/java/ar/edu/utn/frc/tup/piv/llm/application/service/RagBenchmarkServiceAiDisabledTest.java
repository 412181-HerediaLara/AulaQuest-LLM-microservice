package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * AC-3 / AC-7: RagBenchmarkService saltea (no falla) cohortes sin IA;
 * con AI_ENABLED abre AiCallScope con la cohorte por caso.
 */
class RagBenchmarkServiceAiDisabledTest {

  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();

  private EmbeddingInvocationService embeddings;
  private VectorStorePort vectorStore;
  private LexicalSearchPort lexicalSearch;
  private SupportPolicyPort supportPolicies;
  private RagBenchmarkDocumentQueryPort documents;
  private RagBenchmarkPort repository;

  @BeforeEach
  void setUp() {
    embeddings = mock(EmbeddingInvocationService.class);
    vectorStore = mock(VectorStorePort.class);
    lexicalSearch = mock(LexicalSearchPort.class);
    supportPolicies = () -> new SupportPolicy(0.10, 5, 1);
    documents = mock(RagBenchmarkDocumentQueryPort.class);
    repository = mock(RagBenchmarkPort.class);

    when(repository.findRunByIdempotencyKey(any())).thenReturn(Optional.empty());
  }

  private RagBenchmarkService createService(CourseAiGuard guard) {
    return createService(guard, embeddings);
  }

  private RagBenchmarkService createService(
      CourseAiGuard guard, EmbeddingInvocationService embeddingService) {
    return new RagBenchmarkService(
        new RagBenchmarkService.Retrieval(
            embeddingService, vectorStore, lexicalSearch, supportPolicies, Duration.ofSeconds(8)),
        documents,
        repository,
        guard);
  }

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  void benchmarkSinAiRechazaSinMedirNiGuardarCorrida(CourseAiMode mode) {
    CourseAiGuard guard = new CourseAiGuard(id -> mode);
    RagBenchmarkService service = createService(guard);

    assertThatThrownBy(() -> service.execute(cohort, null))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(cohort);
          assertThat(e.domain()).isEqualTo(AiCallDomain.RAG);
        });

    verify(embeddings, never()).embedWithCourseModel(any(), anyString(), any());
    verify(repository, never()).findActiveCases(any());
    verify(repository, never()).saveRun(any(), any());
  }

  @Test
  void benchmarkConAiEnabledAbreAiCallScopePorCaso() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);
    RagBenchmarkService service = createService(guard);

    RagBenchmarkCase item =
        new RagBenchmarkCase(
            UUID.randomUUID(),
            cohort,
            "¿Qué es Kubernetes?",
            documentId,
            "k8s.pdf",
            1,
            false,
            true);
    when(repository.findActiveCases(cohort)).thenReturn(List.of(item));

    RagDocument activeDoc =
        new RagDocument(
            new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("k8s.pdf", 100, 1, 1, "p"),
            new RagDocument.Lifecycle(true));
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(activeDoc));

    AtomicReference<UUID> observedCohort = new AtomicReference<>();
    AtomicReference<AiCallDomain> observedDomain = new AtomicReference<>();

    when(embeddings.embedWithCourseModel(any(), anyString(), any()))
        .thenAnswer(invocation -> {
          observedCohort.set(AiCallScope.current().courseCohortId());
          observedDomain.set(AiCallScope.current().domain());
          return new EmbeddingResult(new float[768], "provider", "model");
        });

    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(
            List.of(
                DocumentChunk.nuevo(cohort, documentId, "k8s.pdf", 1, 0, "Kubernetes es orquestador")
                    .conSimilitud(0.95)));

    RagBenchmarkRun run = service.execute(cohort, null, RagModality.CON_IA);

    assertThat(run).isNotNull();
    assertThat(run.totalCases()).isEqualTo(1);
    assertThat(run.successfulCases()).isEqualTo(1);
    // El embedding de la medición es de plataforma (sin curso): no descuenta de la bolsa del curso.
    assertThat(observedCohort.get()).isNull();
    assertThat(observedDomain.get()).isEqualTo(AiCallDomain.PLATFORM);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
    verify(embeddings).embedWithCourseModel(any(), anyString(), any());
  }

  @Test
  void benchmarkSinIaConEmbeddingsLocalesMide() {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohort)).thenReturn(true);
    RagBenchmarkService service = createService(
        new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> CalibrationPermission.DENIED, inProcess));
    when(repository.findActiveCases(cohort)).thenReturn(List.of(new RagBenchmarkCase(
        UUID.randomUUID(), cohort, "¿Qué es Kubernetes?", documentId, "k8s.pdf", 1, false, true)));
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(new RagDocument(
        new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("k8s.pdf", 100, 1, 1, "p"),
        new RagDocument.Lifecycle(true))));
    when(embeddings.embedWithCourseModel(any(), anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], InProcessEmbeddings.PROVIDER, "e5"));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(
            DocumentChunk.nuevo(cohort, documentId, "k8s.pdf", 1, 0, "Kubernetes es orquestador")
                .conSimilitud(0.95)));

    RagBenchmarkRun run = service.execute(cohort, null, RagModality.CON_IA);

    assertThat(run.successfulCases()).isEqualTo(1);
  }

  // El benchmark de un curso sin IA mide con el modelo del curso y nunca con el global pago.
  @Test
  void benchmarkSinIaMideConElModeloDelCursoYNoLlamaAlProveedorPago() {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohort)).thenReturn(true);
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var paidDeployment = deployment(deployments, "gemini", "text-embedding-004");
    var localDeployment = deployment(deployments, "onnx-local", "multilingual-e5-base");
    when(configs.findConfiguration(ModelFunction.EMBEDDING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(paidDeployment, true)));
    when(configs.findConfiguration(ModelFunction.EMBEDDING, cohort))
        .thenReturn(Optional.of(new FunctionModelConfiguration(localDeployment, true)));
    var adapter = mock(EmbeddingPort.class);
    AtomicReference<String> providerUsed = new AtomicReference<>();
    when(adapter.embedQuery(any(), anyString()))
        .thenAnswer(invocation -> {
          ModelDeploymentSummary used = invocation.getArgument(0);
          providerUsed.set(used.provider());
          return new EmbeddingResult(new float[768], used.provider(), used.modelId());
        });
    var embeddingService = new EmbeddingInvocationService(configs, deployments, adapter);
    RagBenchmarkService service = createService(
        new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> CalibrationPermission.DENIED, inProcess),
        embeddingService);
    when(repository.findActiveCases(cohort)).thenReturn(List.of(new RagBenchmarkCase(
        UUID.randomUUID(), cohort, "¿Qué es Kubernetes?", documentId, "k8s.pdf", 1, false, true)));
    when(documents.findActiveByCourse(cohort)).thenReturn(List.of(new RagDocument(
        new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("k8s.pdf", 100, 1, 1, "p"),
        new RagDocument.Lifecycle(true))));
    when(vectorStore.searchTopK(any(), any(), any(), anyInt()))
        .thenReturn(List.of(
            DocumentChunk.nuevo(cohort, documentId, "k8s.pdf", 1, 0, "Kubernetes es orquestador")
                .conSimilitud(0.95)));

    RagBenchmarkRun run = service.execute(cohort, null, RagModality.CON_IA);

    assertThat(run.successfulCases()).isEqualTo(1);
    assertThat(providerUsed.get()).isEqualTo("onnx-local");
  }

  private static UUID deployment(
      ModelDeploymentRepository deployments, String provider, String modelId) {
    UUID id = UUID.randomUUID();
    when(deployments.byId(id))
        .thenReturn(Optional.of(new ModelDeploymentSummary(id, provider, modelId, "1", "ENABLED")));
    return id;
  }
}
