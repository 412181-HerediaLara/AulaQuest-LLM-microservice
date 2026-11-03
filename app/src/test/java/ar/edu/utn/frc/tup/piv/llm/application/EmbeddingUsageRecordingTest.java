package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallLogWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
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
import org.mockito.ArgumentCaptor;

/** LLM-EP09-H03 (#3951): cada llamada de embeddings (individual o por lote) queda en el registro
 * que lee el panel de costos y cuotas, con la función EMBEDDING y los tokens reales que informó el
 * proveedor; si no informa, la estimación del Gateway. */
class EmbeddingUsageRecordingTest {
  private static final GatewayPolicy FAST =
      new GatewayPolicy(1, Duration.ZERO, 5, 50f, Duration.ofMinutes(1));

  private final GatewayUsageLog usage = new GatewayUsageLog();
  private final EmbeddingPort port = mock(EmbeddingPort.class, Answers.CALLS_REAL_METHODS);

  private EmbeddingInvocationService service() {
    return service(usage);
  }

  private EmbeddingInvocationService service(GatewayUsageLog log) {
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
        configs, deployments, port, new GatewayExecutor(FAST, new GatewayBudget(), log));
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

  // L7 · CA2: con atribución, la consulta y el lote quedan en el registro con dominio y curso.
  @Test
  void anAttributedCallIsPersistedWithItsDomainAndCourse() {
    var callLog = mock(AiCallLogPort.class);
    var persisted = new GatewayUsageLog(null,
        new AiCallCostCalculator(new GatewayProperties(), null, null),
        AiCallLogWriter.synchronous(callLog), null);
    var grader = new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, UUID.randomUUID(), null);
    doReturn(new EmbeddingResult(new float[768], "onnx-local", "multilingual-e5-base", 9))
        .when(port)
        .embed("respuesta");
    doReturn(List.of(new EmbeddingResult(new float[768], "onnx-local", "multilingual-e5-base", 5)))
        .when(port)
        .embedBatch(org.mockito.ArgumentMatchers.anyList());

    service(persisted).embed("respuesta", Duration.ofSeconds(1), grader);
    service(persisted).embedBatch(List.of("fragmento"), Duration.ofSeconds(1), grader);

    var entries = ArgumentCaptor.forClass(AiCallEntry.class);
    verify(callLog, times(2)).save(entries.capture());
    assertThat(entries.getAllValues()).extracting(AiCallEntry::attribution).containsOnly(grader);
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
