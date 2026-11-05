package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallLogWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

class EmbeddingInvocationServiceTest {

  @Test
  void embedsWhenTheFunctionIsEnabled() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg1 = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg1));
    var adapter = port();
    when(adapter.embed("hola"))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    var result = service.embed("hola", Duration.ofSeconds(1));

    assertThat(result.vector()).hasSize(768);
  }

  @Test
  void failsWhenTheFunctionHasNoModelAssigned() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.empty());
    var adapter = port();
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embed("hola", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void failsWhenTheFunctionIsDisabled() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg2 = asignado(deployments, "fake", "fake-embedding-768", "1", false);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg2));
    var adapter = port();
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embed("hola", Duration.ofSeconds(1)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void rejectsANullVectorForASingleEmbed() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg3 = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg3));
    var adapter = port();
    when(adapter.embed(any())).thenReturn(new EmbeddingResult(null, "fake", "fake-embedding-768"));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embed("hola", Duration.ofSeconds(1)))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void rejectsAVectorWithTheWrongDimension() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg4 = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg4));
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[10], "fake", "fake-embedding-768"));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embed("hola", Duration.ofSeconds(1)))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void rejectsAVectorWithNonFiniteComponents() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    float[] vector = new float[768];
    vector[7] = Float.NaN;
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(vector, "fake", "fake-embedding-768"));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embed("hola", Duration.ofSeconds(1)))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void embedBatchRejectsANonFiniteVector() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    float[] vector = new float[768];
    vector[0] = Float.POSITIVE_INFINITY;
    when(adapter.embedBatch(any()))
        .thenReturn(List.of(new EmbeddingResult(vector, "fake", "fake-embedding-768")));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(
            () -> service.embedBatch(List.of("a"), Duration.ofSeconds(1)))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void everyBatchSizeAndTextLengthKeepsOneVectorPerText() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embedBatch(any()))
        .thenAnswer(
            invocation -> {
              List<String> texts = invocation.getArgument(0);
              List<EmbeddingResult> results = new ArrayList<>();
              for (int i = 0; i < texts.size(); i++) {
                results.add(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
              }
              return results;
            });
    var service =
        new EmbeddingInvocationService(configs, deployments, adapter);
    int[] lengths = {0, 1, 510, 511, 5000};

    for (int size : new int[] {0, 1, 16, 17, 1000}) {
      List<String> texts = new ArrayList<>();
      for (int i = 0; i < size; i++) {
        texts.add("x".repeat(lengths[i % lengths.length]));
      }

      var results = service.embedBatch(texts, Duration.ofSeconds(5));

      assertThat(results).hasSize(size);
    }
  }

  @Test
  void rejectsANullResultForASingleEmbed() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed(any())).thenReturn(null);
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embed("hola", Duration.ofSeconds(1)))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void embedWithCourseModelRejectsANullResult() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed(any())).thenReturn(null);
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(
            () -> service.embedWithCourseModel(UUID.randomUUID(), "hola", Duration.ofSeconds(1)))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void aNullBatchOfTextsReturnsEmptyWithoutCallingTheAdapter() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var adapter = port();
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThat(service.embedBatch(null, Duration.ofSeconds(1))).isEmpty();
    verifyNoInteractions(adapter);
  }

  @Test
  void embedBatchRejectsANullBatchFromTheAdapter() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embedBatch(any())).thenReturn(null);
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embedBatch(List.of("a"), Duration.ofSeconds(1)))
        .isInstanceOf(InvalidEmbeddingException.class);
  }

  @Test
  void embedBatchToleratesIndividualNullVectors() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg5 = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg5));
    var adapter = port();
    when(adapter.embedBatch(any()))
        .thenReturn(
            List.of(
                new EmbeddingResult(new float[768], "fake", "fake-embedding-768"),
                new EmbeddingResult(null, "fake", "fake-embedding-768")));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    var results = service.embedBatch(List.of("a", "b"), Duration.ofSeconds(1));

    assertThat(results).hasSize(2);
    assertThat(results.get(1).vector()).isNull();
  }

  @Test
  void cutsTheCallWhenTheAdapterExceedsTheConfiguredTimeout() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg6 = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg6));
    var adapter = port();
    when(adapter.embed(any()))
        .thenAnswer(
            invocation -> {
              Thread.sleep(300);
              return new EmbeddingResult(new float[768], "fake", "fake-embedding-768");
            });
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embed("hola", Duration.ofMillis(50)))
        .isInstanceOf(EmbeddingTimeoutException.class);
  }

  @Test
  void embedBatchOfAnEmptyListReturnsEmptyWithoutCallingTheAdapter() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var adapter = port();
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThat(service.embedBatch(List.of(), Duration.ofSeconds(1))).isEmpty();
  }

  @Test
  void passesTheResolvedDeploymentToThePort() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "onnx-local", "multilingual-e5-base", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embedQuery(any(), eq("hola")))
        .thenReturn(new EmbeddingResult(new float[768], "onnx-local", "multilingual-e5-base"));
    when(adapter.embedDocuments(any(), eq(List.of("chunk"))))
        .thenReturn(
            List.of(new EmbeddingResult(new float[768], "onnx-local", "multilingual-e5-base")));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    service.embed("hola", Duration.ofSeconds(1));
    service.embedBatch(List.of("chunk"), Duration.ofSeconds(1));

    verify(adapter)
        .embedQuery(argThat(deployment -> deployment != null && "onnx-local".equals(deployment.provider())), eq("hola"));
    verify(adapter)
        .embedDocuments(
            argThat(
                deployment -> deployment != null && "multilingual-e5-base".equals(deployment.modelId())),
            eq(List.of("chunk")));
  }

  @Test
  void embedBatchRejectsAVectorWithTheWrongDimension() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "onnx-local", "otro-modelo", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embedBatch(any()))
        .thenReturn(
            List.of(
                new EmbeddingResult(new float[768], "onnx-local", "otro-modelo"),
                new EmbeddingResult(new float[384], "onnx-local", "otro-modelo")));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThatThrownBy(() -> service.embedBatch(List.of("a", "b"), Duration.ofSeconds(1)))
        .isInstanceOf(InvalidEmbeddingException.class)
        .hasMessageContaining("384");
  }

  @Test
  void embedBatchToleratesEmptyVectorsForChunksThatCouldNotBeVectorized() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    java.util.ArrayList<EmbeddingResult> batch = new java.util.ArrayList<>();
    batch.add(new EmbeddingResult(new float[0], "fake", "fake-embedding-768"));
    batch.add(null);
    batch.add(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    when(adapter.embedBatch(any())).thenReturn(batch);
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    assertThat(service.embedBatch(List.of("", "x", "y"), Duration.ofSeconds(1))).hasSize(3);
  }

  // LLM-EP12-H02: con el plazo del corrector agotado, ni la consulta ni el lote llaman al adaptador.
  @Test
  void withoutTimeLeftInTheDeadlineTheAdapterIsNotCalled() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    var service = new EmbeddingInvocationService(configs, deployments, adapter);
    OperationDeadline spent = () -> Duration.ZERO;

    assertThatThrownBy(() -> service.embed("hola", Duration.ofSeconds(1), AiCallAttribution.NONE, spent, ModelFunction.EMBEDDING))
        .isInstanceOf(EmbeddingTimeoutException.class);
    assertThatThrownBy(() -> service.embedBatch(
            List.of("a"), Duration.ofSeconds(1), AiCallAttribution.NONE, spent, ModelFunction.EMBEDDING))
        .isInstanceOf(EmbeddingTimeoutException.class);
    verifyNoInteractions(adapter);
  }

  // Con tiempo, el plazo no cambia el resultado; un lote vacío no consulta nada.
  @Test
  void withTimeLeftTheDeadlineDoesNotChangeTheResult() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed("hola"))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    when(adapter.embedBatch(any()))
        .thenReturn(List.of(new EmbeddingResult(new float[768], "fake", "fake-embedding-768")));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);
    OperationDeadline plenty = () -> Duration.ofSeconds(10);

    assertThat(service.embed("hola", Duration.ofSeconds(1), AiCallAttribution.NONE, plenty, ModelFunction.EMBEDDING).vector())
        .hasSize(768);
    assertThat(service.embedBatch(List.of("a"), Duration.ofSeconds(1), AiCallAttribution.NONE, plenty, ModelFunction.EMBEDDING))
        .hasSize(1);
    assertThat(service.embedBatch(List.of(), Duration.ofSeconds(1), AiCallAttribution.NONE, plenty, ModelFunction.EMBEDDING))
        .isEmpty();
  }

  // Sin atribución explícita, la llamada se registra con el alcance del llamador (p. ej. RAG).
  @Test
  void withoutExplicitAttributionTheCallerScopeIsRecorded() {
    var saved = new ArrayList<AiCallEntry>();
    var service = serviceRecordingInto(saved);
    var course = UUID.randomUUID();

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, course, null),
        () -> service.embed("hola", Duration.ofSeconds(1)));

    assertThat(saved).hasSize(1);
    assertThat(saved.get(0).attribution().domain()).isEqualTo(AiCallDomain.RAG);
    assertThat(saved.get(0).attribution().courseCohortId()).isEqualTo(course);
  }

  // El lote (ingesta, reindexado) toma el alcance igual que la consulta.
  @Test
  void aBatchWithoutExplicitAttributionRecordsTheCallerScope() {
    var saved = new ArrayList<AiCallEntry>();
    var service = serviceRecordingInto(saved);
    var course = UUID.randomUUID();

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, course, null),
        () -> service.embedBatch(List.of("a"), Duration.ofSeconds(1)));

    assertThat(saved).hasSize(1);
    assertThat(saved.get(0).attribution().domain()).isEqualTo(AiCallDomain.RAG);
    assertThat(saved.get(0).attribution().courseCohortId()).isEqualTo(course);
  }

  // Una atribución pasada a mano manda sobre el alcance que haya abierto un llamador de afuera.
  @Test
  void anExplicitAttributionWinsOverTheCallerScope() {
    var saved = new ArrayList<AiCallEntry>();
    var service = serviceRecordingInto(saved);
    var student = UUID.randomUUID();

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, UUID.randomUUID(), null),
        () -> service.embed(
            "hola",
            Duration.ofSeconds(1),
            new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, null, student)));

    assertThat(saved).hasSize(1);
    assertThat(saved.get(0).attribution().domain()).isEqualTo(AiCallDomain.OPEN_ANSWER_GRADER);
    assertThat(saved.get(0).attribution().userId()).isEqualTo(student);
  }

  // Sin atribución ni alcance no se inventa dominio: queda sin atribuir y no falla.
  @Test
  void withoutAnyAttributionTheCallIsRecordedAsUnattributed() {
    var saved = new ArrayList<AiCallEntry>();
    var service = serviceRecordingInto(saved);

    service.embed("hola", Duration.ofSeconds(1));

    assertThat(saved).hasSize(1);
    assertThat(saved.get(0).attribution().domain()).isEqualTo(AiCallDomain.UNATTRIBUTED);
    assertThat(saved.get(0).attribution().courseCohortId()).isNull();
  }

  /** Servicio con un Gateway real cuyo registro de llamadas se guarda en {@code saved}. */
  private EmbeddingInvocationService serviceRecordingInto(List<AiCallEntry> saved) {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed("hola"))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    when(adapter.embedBatch(any()))
        .thenReturn(List.of(new EmbeddingResult(new float[768], "fake", "fake-embedding-768")));
    AiCallLogPort log = new AiCallLogPort() {
      @Override
      public void save(AiCallEntry entry) {
        saved.add(entry);
      }

      @Override
      public List<AiDailyUsage> successfulUsageSince(Instant since) {
        return List.of();
      }
    };
    var executor = new GatewayExecutor(
        new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofSeconds(30)),
        new GatewayBudget(),
        new GatewayUsageLog(
            null,
            new AiCallCostCalculator(new GatewayProperties(), null, null),
            AiCallLogWriter.synchronous(log),
            null));
    return new EmbeddingInvocationService(configs, deployments, adapter, executor);
  }

  // #240: quien llama elige el presupuesto (el corrector, OPEN_ANSWER_GRADER); el modelo sigue
  // siendo el de embedding y las firmas del RAG siguen contando en EMBEDDING.
  @Test
  void theCallerChoosesTheBudgetAndTheRagKeepsEmbedding() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var budget = new GatewayBudget();
    var service = new EmbeddingInvocationService(configs, deployments, adapter,
        new GatewayExecutor(GatewayPolicy.disabled(), budget, new GatewayUsageLog()));

    service.embed("corrector", Duration.ofSeconds(1), AiCallAttribution.NONE,
        () -> Duration.ofSeconds(10), ModelFunction.OPEN_ANSWER_GRADER);
    service.embed("rag", Duration.ofSeconds(1));

    assertThat(budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).calls()).isEqualTo(1);
    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isEqualTo(1);
  }

  // Con el presupuesto del corrector agotado no se llama al adaptador; el del RAG no se toca.
  @Test
  void anExhaustedCallerBudgetDoesNotCallTheAdapter() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    var budget = new GatewayBudget();
    budget.setLimit(ModelFunction.OPEN_ANSWER_GRADER,
        new GatewayBudget.Limit(1, java.math.BigDecimal.TEN));
    budget.record(ModelFunction.OPEN_ANSWER_GRADER, java.math.BigDecimal.ZERO);
    var service = new EmbeddingInvocationService(configs, deployments, adapter,
        new GatewayExecutor(GatewayPolicy.disabled(), budget, new GatewayUsageLog()));

    assertThatThrownBy(() -> service.embedBatch(List.of("a"), Duration.ofSeconds(1),
            AiCallAttribution.NONE, () -> Duration.ofSeconds(10), ModelFunction.OPEN_ANSWER_GRADER))
        .isInstanceOf(BudgetExceededException.class);
    verifyNoInteractions(adapter);
    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isZero();
  }

  // Sin función de presupuesto, falla con un mensaje claro y sin llamar al adaptador.
  @Test
  void aMissingBudgetFailsClearlyWithoutCallingTheAdapter() {
    var adapter = port();
    var service = new EmbeddingInvocationService(
        mock(FunctionModelAssignmentPort.class), mock(ModelDeploymentRepository.class), adapter);

    assertThatThrownBy(() -> service.embed("a", Duration.ofSeconds(1), AiCallAttribution.NONE,
            null, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("budget");
    assertThatThrownBy(() -> service.embedBatch(List.of("a"), Duration.ofSeconds(1),
            AiCallAttribution.NONE, null, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("budget");
    verifyNoInteractions(adapter);
  }

  @Test
  void withoutExplicitAttributionInheritsTheActiveScope() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var executor = spy(GatewayExecutor.disabled());
    var seen = new java.util.concurrent.atomic.AtomicReference<AiCallAttribution>();
    doAnswer(
            invocation -> {
              GatewayExecutor.Spec<?> spec = invocation.getArgument(0);
              seen.set(spec.attribution());
              return invocation.callRealMethod();
            })
        .when(executor)
        .run(any(), any());
    var service = new EmbeddingInvocationService(configs, deployments, adapter, executor);
    var course = UUID.randomUUID();

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, course, null),
        () -> service.embed("hola", Duration.ofSeconds(1)));

    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.RAG);
    assertThat(seen.get().courseCohortId()).isEqualTo(course);
  }

  @Test
  void explicitAttributionWinsOverTheActiveScope() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var executor = spy(GatewayExecutor.disabled());
    var seen = new java.util.concurrent.atomic.AtomicReference<AiCallAttribution>();
    doAnswer(
            invocation -> {
              GatewayExecutor.Spec<?> spec = invocation.getArgument(0);
              seen.set(spec.attribution());
              return invocation.callRealMethod();
            })
        .when(executor)
        .run(any(), any());
    var service = new EmbeddingInvocationService(configs, deployments, adapter, executor);
    var explicit =
        new AiCallAttribution(
            AiCallDomain.TUTOR, UUID.randomUUID(), UUID.randomUUID());

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, UUID.randomUUID(), null),
        () -> service.embed("hola", Duration.ofSeconds(1), explicit));

    assertThat(seen.get()).isEqualTo(explicit);
  }

  @Test
  void theCourseScopeSelectsTheCourseEmbeddingModel() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var global = asignado(deployments, "fake", "global-embedding", "1", true);
    var course = UUID.randomUUID();
    var courseCfg = asignado(deployments, "fake", "course-embedding", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(global));
    when(configs.findConfiguration(ModelFunction.EMBEDDING, course))
        .thenReturn(Optional.of(courseCfg));
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "course-embedding"));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.RAG, course, null),
        () -> service.embed("hola", Duration.ofSeconds(1)));

    verify(adapter)
        .embedQuery(
            argThat(deployment -> "course-embedding".equals(deployment.modelId())), eq("hola"));
  }

  // El benchmark mide con el modelo del curso, pero la llamada no se imputa a la cohorte.
  @Test
  void embedWithCourseModelUsesTheCourseDeploymentWithoutChargingTheCourseBag() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var global = asignado(deployments, "fake", "global-embedding", "1", true);
    var course = UUID.randomUUID();
    var courseCfg = asignado(deployments, "onnx-local", "course-embedding", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(global));
    when(configs.findConfiguration(ModelFunction.EMBEDDING, course))
        .thenReturn(Optional.of(courseCfg));
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "onnx-local", "course-embedding"));
    var executor = spy(GatewayExecutor.disabled());
    var seen = new java.util.concurrent.atomic.AtomicReference<AiCallAttribution>();
    doAnswer(
            invocation -> {
              GatewayExecutor.Spec<?> spec = invocation.getArgument(0);
              seen.set(spec.attribution());
              return invocation.callRealMethod();
            })
        .when(executor)
        .run(any(), any());
    var service = new EmbeddingInvocationService(configs, deployments, adapter, executor);

    AiCallScope.with(
        new AiCallAttribution(AiCallDomain.PLATFORM, null, null),
        () -> service.embedWithCourseModel(course, "hola", Duration.ofSeconds(1)));

    verify(adapter)
        .embedQuery(
            argThat(deployment -> "course-embedding".equals(deployment.modelId())), eq("hola"));
    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.PLATFORM);
    assertThat(seen.get().courseCohortId()).isNull();
  }

  // Sin modelo propio del curso, el benchmark usa el global (misma regla que la consulta).
  @Test
  void embedWithCourseModelFallsBackToTheGlobalModel() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var global = asignado(deployments, "onnx-local", "global-embedding", "1", true);
    var course = UUID.randomUUID();
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(global));
    when(configs.findConfiguration(ModelFunction.EMBEDDING, course))
        .thenReturn(Optional.empty());
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "onnx-local", "global-embedding"));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    service.embedWithCourseModel(course, "hola", Duration.ofSeconds(1));

    verify(adapter)
        .embedQuery(
            argThat(deployment -> "global-embedding".equals(deployment.modelId())), eq("hola"));
  }

  // Un proveedor en proceso no consume el tope diario de la función.
  @Test
  void inProcessEmbeddingsDoNotConsumeTheDailyBudget() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "onnx-local", "multilingual-e5-base", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "onnx-local", "multilingual-e5-base"));
    var budget = new GatewayBudget();
    var service = new EmbeddingInvocationService(configs, deployments, adapter,
        new GatewayExecutor(GatewayPolicy.disabled(), budget, new GatewayUsageLog()));

    service.embed("hola", Duration.ofSeconds(1));

    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isZero();
  }

  // Los proveedores externos siguen contando igual que antes.
  @Test
  void externalEmbeddingsKeepConsumingTheDailyBudget() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg = asignado(deployments, "fake", "fake-embedding-768", "1", true);
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(cfg));
    var adapter = port();
    when(adapter.embed(any()))
        .thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var budget = new GatewayBudget();
    var service = new EmbeddingInvocationService(configs, deployments, adapter,
        new GatewayExecutor(GatewayPolicy.disabled(), budget, new GatewayUsageLog()));

    service.embed("hola", Duration.ofSeconds(1));

    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isEqualTo(1);
  }

  /** Mock que conserva los métodos {@code default} del puerto: el servicio llama
   * a {@code embedQuery}/{@code embedDocuments}, que por defecto delegan en
   * {@code embed}/{@code embedBatch}, que son los que stubbean estos tests. */
  private static EmbeddingPort port() {
    return mock(EmbeddingPort.class, Answers.CALLS_REAL_METHODS);
  }

  /**
   * Desde la V26 la asignación función→modelo guarda el id del despliegue; proveedor y modelo se
   * leen de {@code ModelDeploymentRepository}. Registra el despliegue en el mock y devuelve el
   * Config correspondiente.
   */
  private static FunctionModelConfiguration asignado(
      ModelDeploymentRepository deployments,
      String provider,
      String modelId,
      String modelVersion,
      boolean enabled) {
    UUID deploymentId = UUID.randomUUID();
    // doReturn/when: este helper se invoca dentro de otro when(...), y Mockito no admite when()
    // anidado.
    doReturn(
            Optional.of(
                new ModelDeploymentSummary(
                    deploymentId, provider, modelId, modelVersion, "ENABLED")))
        .when(deployments)
        .byId(deploymentId);
    return new FunctionModelConfiguration(deploymentId, enabled);
  }
}
