package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

class EmbeddingOpenAnswerSimilarityTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(3);
  private static final AiCallAttribution NONE = AiCallAttribution.NONE;
  // El plazo del camino con IA viaja tal cual a las dos llamadas.
  private static final OperationDeadline DEADLINE = () -> Duration.ofSeconds(9);
  // #240: las dos llamadas cuentan en el presupuesto del corrector, no en el del RAG.
  private static final ModelFunction GRADER = ModelFunction.OPEN_ANSWER_GRADER;

  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final EmbeddingOpenAnswerSimilarity similarity =
      new EmbeddingOpenAnswerSimilarity(embeddings, TIMEOUT);

  @Test
  void returnsTheCosineWithTheClosestFragment() {
    when(embeddings.embed("respuesta", TIMEOUT, NONE, DEADLINE, GRADER)).thenReturn(vector(1, 0));
    when(embeddings.embedBatch(List.of("lejos", "cerca"), TIMEOUT, NONE, DEADLINE, GRADER))
        .thenReturn(List.of(vector(0, 1), vector(1, 0.1f)));

    double measured = similarity.similarity("respuesta", List.of("lejos", "cerca"), DEADLINE);

    assertThat(measured).isCloseTo(0.995, within(0.001));
  }

  @Test
  void skipsFragmentsThatCouldNotBeVectorized() {
    when(embeddings.embed("respuesta", TIMEOUT, NONE, DEADLINE, GRADER)).thenReturn(vector(1, 0));
    when(embeddings.embedBatch(any(), any(), any(), any(), any()))
        .thenReturn(Arrays.asList(null, new EmbeddingResult(new float[0], "onnx", "e5"),
            vector(1, 0)));

    assertThat(similarity.similarity("respuesta", List.of("a", "b", "c"), DEADLINE))
        .isCloseTo(1.0, within(1e-6));
  }

  @Test
  void withoutAnyVectorizedFragmentTheAiIsUnavailable() {
    when(embeddings.embed("respuesta", TIMEOUT, NONE, DEADLINE, GRADER)).thenReturn(vector(1, 0));
    when(embeddings.embedBatch(any(), any(), any(), any(), any())).thenReturn(Arrays.asList((EmbeddingResult) null));

    assertThatThrownBy(() -> similarity.similarity("respuesta", List.of("a"), DEADLINE))
        .isInstanceOf(AiCorrectionUnavailableException.class);
  }

  @Test
  void aGatewayFailureMeansTheAiIsUnavailable() {
    when(embeddings.embed(anyString(), any(), any(), any(), any()))
        .thenThrow(new EmbeddingTimeoutException("timeout"));

    assertThatThrownBy(() -> similarity.similarity("respuesta", List.of("a"), DEADLINE))
        .isInstanceOf(AiCorrectionUnavailableException.class)
        .hasMessageContaining("EmbeddingTimeoutException");
  }

  // L7 · CA2: las dos llamadas viajan con el corrector y el curso, para que cuenten en la bolsa.
  @Test
  void bothCallsCarryTheGraderAndTheCourse() {
    var grader = new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, UUID.randomUUID(), null);
    when(embeddings.embed("respuesta", TIMEOUT, grader, DEADLINE, GRADER)).thenReturn(vector(1, 0));
    when(embeddings.embedBatch(List.of("a"), TIMEOUT, grader, DEADLINE, GRADER)).thenReturn(List.of(vector(1, 0)));

    double measured =
        AiCallScope.with(grader, () -> similarity.similarity("respuesta", List.of("a"), DEADLINE));

    assertThat(measured).isCloseTo(1.0, within(1e-6));
  }

  private static EmbeddingResult vector(float... values) {
    return new EmbeddingResult(values, "onnx", "e5");
  }
  // Plazo: si la consulta se come el plazo, el lote no llama al adaptador ni deja una fila en el
  // registro de embeddings, que comparte el RAG. Servicio y Gateway reales, adaptador simulado.
  @Test
  void whenTheQueryUsesUpTheDeadlineTheBatchIsNotCalledNorRecorded() {
    var configs = mock(FunctionModelAssignmentPort.class);
    var deployments = mock(ModelDeploymentPort.class);
    var deploymentId = UUID.randomUUID();
    when(configs.findConfiguration(ModelFunction.EMBEDDING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deploymentId, true)));
    when(deployments.byId(deploymentId)).thenReturn(Optional.of(
        new ModelDeploymentSummary(deploymentId, "fake", "fake-embedding-768", "1", "ENABLED")));
    var left = new AtomicReference<>(Duration.ofSeconds(9));
    var adapter = mock(EmbeddingPort.class, Answers.CALLS_REAL_METHODS);
    when(adapter.embed("respuesta")).thenAnswer(invocation -> {
      left.set(Duration.ZERO);
      return new EmbeddingResult(new float[768], "fake", "fake-embedding-768");
    });
    var usageLog = new GatewayUsageLog();
    var real = new EmbeddingOpenAnswerSimilarity(new EmbeddingInvocationService(configs, deployments,
        adapter, new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), usageLog)), TIMEOUT);

    assertThatThrownBy(() -> real.similarity("respuesta", List.of("a"), left::get))
        .isInstanceOf(AiCorrectionUnavailableException.class)
        .hasMessageContaining("EmbeddingTimeoutException");
    verify(adapter, never()).embedBatch(any());
    assertThat(usageLog.recent(10)).singleElement().satisfies(call -> {
      assertThat(call.outcome()).isEqualTo(GatewayUsageLog.Outcome.OK);
      assertThat(call.function()).as("#240: presupuesto del corrector").isEqualTo(GRADER);
    });
  }
}
