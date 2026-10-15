package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

/** LLM-EP09-H03 (#3951): cada llamada de embeddings (individual o por lote) queda en el registro
 * que lee el panel de costos y cuotas, con la función EMBEDDING y los tokens reales que informó el
 * proveedor; si no informa, la estimación del Gateway. */
class EmbeddingUsageRecordingTest {
  private static final GatewayPolicy FAST =
      new GatewayPolicy(1, Duration.ZERO, 5, 50f, Duration.ofMinutes(1));

  private final GatewayUsageLog usage = new GatewayUsageLog();
  private final EmbeddingPort port = mock(EmbeddingPort.class, Answers.CALLS_REAL_METHODS);

  private EmbeddingInvocationService service() {
    UUID deploymentId = UUID.randomUUID();
    var configs = mock(FunctionModelAssignmentPort.class);
    when(configs.findConfiguration(ModelFunction.EMBEDDING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(deploymentId, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    doReturn(
            Optional.of(
                new ModelDeploymentSummary(
                    deploymentId, "onnx-local", "multilingual-e5-base", "1", "ENABLED")))
        .when(deployments)
        .byId(deploymentId);
    return new EmbeddingInvocationService(
        configs, deployments, port, new GatewayExecutor(FAST, new GatewayBudget(), usage));
  }

  @Test
  void aBatchIsRecordedOnceAsEmbeddingWithTheTokensTheProviderReported() {
    doReturn(
            List.of(
                new EmbeddingResult(new float[768], "onnx-local", "multilingual-e5-base", 57),
                new EmbeddingResult(new float[768], "onnx-local", "multilingual-e5-base", 0)))
        .when(port)
        .embedBatch(org.mockito.ArgumentMatchers.anyList());

    service().embedBatch(List.of("primer fragmento", "segundo fragmento"), Duration.ofSeconds(1));

    assertThat(usage.recent(10)).singleElement().satisfies(record -> {
      assertThat(record.function()).isEqualTo(ModelFunction.EMBEDDING);
      assertThat(record.provider()).isEqualTo("onnx-local");
      assertThat(record.model()).isEqualTo("multilingual-e5-base");
      assertThat(record.inputTokens()).isEqualTo(57);
      assertThat(record.outputTokens()).isZero();
    });
  }

  @Test
  void aSingleQueryUsesItsReportedTokens() {
    doReturn(new EmbeddingResult(new float[768], "onnx-local", "multilingual-e5-base", 9))
        .when(port)
        .embed("¿qué es un AVL?");

    service().embed("¿qué es un AVL?", Duration.ofSeconds(1));

    assertThat(usage.recent(1).get(0).inputTokens()).isEqualTo(9);
  }

  @Test
  void withoutReportedTokensTheGatewayEstimateIsKept() {
    doReturn(Arrays.asList(new EmbeddingResult(new float[768], "fake", "fake-embedding"), null))
        .when(port)
        .embedBatch(org.mockito.ArgumentMatchers.anyList());
    String text = "un texto de cuarenta caracteres exactos!";

    service().embedBatch(List.of(text, "  "), Duration.ofSeconds(1));

    assertThat(usage.recent(1).get(0).inputTokens())
        .isEqualTo(GatewayUsageLog.estimateTokens(text) + GatewayUsageLog.estimateTokens("  "));
  }
}
