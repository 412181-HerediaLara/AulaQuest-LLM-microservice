package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El corrector de prácticos manda el output_schema al proveedor. */
class GatewayPracticalGraderModelSchemaTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final String SCHEMA = "{\"type\":\"object\",\"required\":[\"criteria\"]}";

  @Test
  void theOutputSchemaTravelsInTheResolvedInvocation() {
    var configs = mock(FunctionModelConfigRepository.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var adapter = mock(ModelInvocationPort.class);
    var executor = mock(GatewayExecutor.class);
    var usage = mock(GatewayUsageLog.class);
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT, true)));
    when(deployments.byId(DEPLOYMENT))
        .thenReturn(Optional.of(new ModelDeploymentSummary(DEPLOYMENT, "GEMINI", "m", "v1", "ENABLED")));
    when(usage.costOf(eq("gemini"), eq("m"), anyInt(), anyInt())).thenReturn(BigDecimal.ONE);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(new ModelInvocationResult("{}", "gemini", "m", 3, 10));
    when(executor.run(any())).thenAnswer(call ->
        ((GatewayExecutor.Spec<?>) call.getArgument(0)).execution().callbacks().call().get());
    var model = new GatewayPracticalGraderModel(configs, deployments, adapter, executor, usage,
        new PracticalInferenceLimits(10, Duration.ofSeconds(5)));

    model.invoke(new InferenceKey("practical-challenge-service", COURSE, UUID.randomUUID()),
        new InferenceOperation.Payload("system", "user", SCHEMA, BigDecimal.ZERO));

    var sent = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(sent.capture());
    assertThat(sent.getValue().responseSchema()).isEqualTo(SCHEMA);
  }
}
