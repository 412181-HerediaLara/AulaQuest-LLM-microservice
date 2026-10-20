package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;

/** Pruebas de atribución de embeddings desde AiCallScope (AC-3). */
class EmbeddingInvocationServiceScopeAttributionTest {

  private static final UUID COHORT_ID = UUID.randomUUID();
  private static final UUID USER_ID = UUID.randomUUID();

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
  private final EmbeddingPort adapter = mock(EmbeddingPort.class, Answers.CALLS_REAL_METHODS);
  private final GatewayExecutor executor = mock(GatewayExecutor.class);
  private EmbeddingInvocationService service;

  @BeforeEach
  void setUp() {
    UUID deploymentId = UUID.randomUUID();
    var summary =
        new ModelDeploymentSummary(
            deploymentId, "test-provider", "test-model", "1.0", "ENABLED");
    doReturn(Optional.of(summary)).when(deployments).byId(deploymentId);
    when(deployments.credentialOf(deploymentId)).thenReturn(Optional.empty());

    var configuration = new FunctionModelConfiguration(deploymentId, true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING))
        .thenReturn(Optional.of(configuration));
    when(configs.findConfiguration(ModelFunction.EMBEDDING, COHORT_ID))
        .thenReturn(Optional.of(configuration));

    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "test-provider", "test-model"));
    when(adapter.embedBatch(any()))
        .thenReturn(
            List.of(new EmbeddingResult(new float[768], "test-provider", "test-model")));

    when(executor.run(any(), any()))
        .thenAnswer(
            invocation -> {
              GatewayExecutor.Spec<?> spec = invocation.getArgument(0);
              return spec.execution().callbacks().call().get();
            });

    service = new EmbeddingInvocationService(configs, deployments, adapter, executor);
  }

  @Test
  void embedBatchInsideScopeWithoutAttributionTakesScopeAttribution() {
    var scopeAttribution =
        new AiCallAttribution(AiCallDomain.RAG, COHORT_ID, USER_ID);

    AiCallScope.with(
        scopeAttribution,
        () -> {
          service.embedBatch(List.of("document text"), Duration.ofSeconds(5));
          return null;
        });

    @SuppressWarnings("unchecked")
    ArgumentCaptor<GatewayExecutor.Spec<List<EmbeddingResult>>> captor =
        ArgumentCaptor.forClass(GatewayExecutor.Spec.class);
    verify(executor).run(captor.capture(), any());

    var actualAttribution = captor.getValue().attribution();
    assertThat(actualAttribution.courseCohortId()).isEqualTo(COHORT_ID);
    assertThat(actualAttribution.domain()).isEqualTo(AiCallDomain.RAG);
    assertThat(actualAttribution.userId()).isEqualTo(USER_ID);
  }

  @Test
  void embedBatchInsideScopeWithNoneAttributionTakesScopeAttribution() {
    var scopeAttribution =
        new AiCallAttribution(AiCallDomain.RAG, COHORT_ID, null);

    AiCallScope.with(
        scopeAttribution,
        () -> {
          service.embedBatch(
              List.of("chunk"), Duration.ofSeconds(5), AiCallAttribution.NONE);
          return null;
        });

    @SuppressWarnings("unchecked")
    ArgumentCaptor<GatewayExecutor.Spec<List<EmbeddingResult>>> captor =
        ArgumentCaptor.forClass(GatewayExecutor.Spec.class);
    verify(executor).run(captor.capture(), any());

    var actualAttribution = captor.getValue().attribution();
    assertThat(actualAttribution.courseCohortId()).isEqualTo(COHORT_ID);
    assertThat(actualAttribution.domain()).isEqualTo(AiCallDomain.RAG);
  }

  @Test
  void embedBatchInsideScopeWithNullAttributionTakesScopeAttribution() {
    var scopeAttribution =
        new AiCallAttribution(AiCallDomain.RAG, COHORT_ID, null);

    AiCallScope.with(
        scopeAttribution,
        () -> {
          service.embedBatch(List.of("chunk"), Duration.ofSeconds(5), null);
          return null;
        });

    @SuppressWarnings("unchecked")
    ArgumentCaptor<GatewayExecutor.Spec<List<EmbeddingResult>>> captor =
        ArgumentCaptor.forClass(GatewayExecutor.Spec.class);
    verify(executor).run(captor.capture(), any());

    var actualAttribution = captor.getValue().attribution();
    assertThat(actualAttribution.courseCohortId()).isEqualTo(COHORT_ID);
    assertThat(actualAttribution.domain()).isEqualTo(AiCallDomain.RAG);
  }

  @Test
  void embedBatchWithExplicitAttributionPreservesExplicitAttribution() {
    UUID otherCohort = UUID.randomUUID();
    var explicitAttribution =
        new AiCallAttribution(AiCallDomain.PLATFORM, otherCohort, null);

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, COHORT_ID, USER_ID),
        () -> {
          service.embedBatch(
              List.of("chunk"), Duration.ofSeconds(5), explicitAttribution);
          return null;
        });

    @SuppressWarnings("unchecked")
    ArgumentCaptor<GatewayExecutor.Spec<List<EmbeddingResult>>> captor =
        ArgumentCaptor.forClass(GatewayExecutor.Spec.class);
    verify(executor).run(captor.capture(), any());

    var actualAttribution = captor.getValue().attribution();
    assertThat(actualAttribution.courseCohortId()).isEqualTo(otherCohort);
    assertThat(actualAttribution.domain()).isEqualTo(AiCallDomain.PLATFORM);
  }

  @Test
  void embedSingleQueryInsideScopeTakesScopeAttribution() {
    var scopeAttribution =
        new AiCallAttribution(AiCallDomain.RAG, COHORT_ID, USER_ID);

    AiCallScope.with(
        scopeAttribution,
        () -> {
          service.embed("query", Duration.ofSeconds(3));
          return null;
        });

    @SuppressWarnings("unchecked")
    ArgumentCaptor<GatewayExecutor.Spec<EmbeddingResult>> captor =
        ArgumentCaptor.forClass(GatewayExecutor.Spec.class);
    verify(executor).run(captor.capture(), any());

    var actualAttribution = captor.getValue().attribution();
    assertThat(actualAttribution.courseCohortId()).isEqualTo(COHORT_ID);
    assertThat(actualAttribution.domain()).isEqualTo(AiCallDomain.RAG);
    assertThat(actualAttribution.userId()).isEqualTo(USER_ID);
  }

  @Test
  void embedOutsideScopeWithoutAttributionStaysNone() {
    service.embedBatch(List.of("standalone chunk"), Duration.ofSeconds(5));

    @SuppressWarnings("unchecked")
    ArgumentCaptor<GatewayExecutor.Spec<List<EmbeddingResult>>> captor =
        ArgumentCaptor.forClass(GatewayExecutor.Spec.class);
    verify(executor).run(captor.capture(), any());

    var actualAttribution = captor.getValue().attribution();
    assertThat(actualAttribution.courseCohortId()).isNull();
    assertThat(actualAttribution.domain()).isEqualTo(AiCallDomain.UNATTRIBUTED);
  }
}
