package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Asistente del evaluador por el AI Gateway: la llamada lleva la key del modelo asignado. */
class GatewayEvaluatorAuthoringModelTest {

  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();
  private static final ModelDeploymentSummary DEPLOYMENT =
      new ModelDeploymentSummary(DEPLOYMENT_ID, "OpenRouter", "openai/gpt-oss-120b", "1", "enabled");

  @Test
  void theCallCarriesTheKeyOfItsDeployment() {
    UUID credential = UUID.randomUUID();
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    when(deployments.credentialOf(DEPLOYMENT_ID)).thenReturn(Optional.of(credential));
    var targets = new ArrayList<GatewayExecutor.Target>();
    var reply = new ModelInvocationResult("ok", "openrouter", "openai/gpt-oss-120b", 10, 5);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      targets.add(call.<GatewayExecutor.Spec<?>>getArgument(0).target());
      return reply;
    });
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, mock(ModelInvocationPort.class), executor);

    assertThat(model.ask("s", "u")).isSameAs(reply);
    assertThat(targets).singleElement()
        .extracting(GatewayExecutor.Target::credentialId).isEqualTo(credential);
  }

  @Test
  void aShortCallCarriesItsOwnOutputCap() {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(eq(ModelFunction.GENERATOR), any()))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.of(DEPLOYMENT));
    var port = mock(ModelInvocationPort.class);
    var reply = new ModelInvocationResult("{}", "openrouter", "openai/gpt-oss-120b", 10, 5);
    when(port.invoke(any(ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation.class)))
        .thenReturn(reply);
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> call.<GatewayExecutor.Spec<?>>getArgument(0)
        .execution().callbacks().call().get());
    var model = new GatewayEvaluatorAuthoringModel(configs, deployments, port, executor);

    assertThat(model.ask("s", "u", 300)).isSameAs(reply);
    var invocation = org.mockito.ArgumentCaptor.forClass(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation.class);
    org.mockito.Mockito.verify(port).invoke(invocation.capture());
    assertThat(invocation.getValue().maxOutputTokens()).isEqualTo(300);
  }
}
