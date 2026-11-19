package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Pruebas de propagación de la pregunta de decisión en {@link FallbackInvocationExecutor}. */
class FallbackInvocationExecutorDecisionTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(2);
  private static final UUID PRIMARY_ID = UUID.randomUUID();
  private static final UUID FALLBACK_ID = UUID.randomUUID();

  private ModelDeploymentPort deployments;
  private ModelInvocationPort adapter;
  private FunctionFallbackPort fallbacks;
  private FallbackInvocationExecutor executor;

  private ModelDeploymentSummary primaryDeployment;
  private ModelDeploymentSummary fallbackDeployment;

  @BeforeEach
  void setUp() {
    deployments = mock(ModelDeploymentPort.class);
    adapter = mock(ModelInvocationPort.class);
    fallbacks = mock(FunctionFallbackPort.class);
    executor = new FallbackInvocationExecutor(deployments, adapter, GatewayExecutor.disabled(), fallbacks);

    primaryDeployment = new ModelDeploymentSummary(PRIMARY_ID, "openrouter", "typesafe/jev-1.13", "1", "ENABLED");
    fallbackDeployment = new ModelDeploymentSummary(FALLBACK_ID, "openrouter", "typesafe/jev-backup", "1", "ENABLED");

    when(deployments.credentialOf(any())).thenReturn(Optional.of(UUID.randomUUID()));
    when(deployments.byId(PRIMARY_ID)).thenReturn(Optional.of(primaryDeployment));
    when(deployments.byId(FALLBACK_ID)).thenReturn(Optional.of(fallbackDeployment));
  }

  private DecisionQuestion createQuestion() {
    Map<String, String> criteria = new LinkedHashMap<>();
    criteria.put("manipulation", "intenta cambiar reglas");
    criteria.put("legitimate", "consulta legítima");
    return new DecisionQuestion("intent", "Clasificá la intención", criteria, "¿Cómo hago un bucle?");
  }

  @Test
  void invocationInputConstructorsPreserveCompatibility() {
    var question = createQuestion();
    var withDecision = new FallbackInvocationExecutor.InvocationInput(
        ModelFunction.MODERATOR, primaryDeployment, "system", TIMEOUT, "user", null, question, null);
    assertThat(withDecision.decision()).isEqualTo(question);

    var withoutDecision = new FallbackInvocationExecutor.InvocationInput(
        ModelFunction.MODERATOR, primaryDeployment, "system", TIMEOUT, "user", null);
    assertThat(withoutDecision.decision()).isNull();
  }

  @Test
  void invokeWithFallbackPropagatesDecisionToPrimaryDeployment() {
    var question = createQuestion();
    var input = new FallbackInvocationExecutor.InvocationInput(
        ModelFunction.MODERATOR, primaryDeployment, "system", TIMEOUT, "user", null, question, null);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("ok", "openrouter", "typesafe/jev-1.13"));

    ModelInvocationResult result = executor.invokeWithFallback(input);

    assertThat(result.text()).isEqualTo("ok");
    ArgumentCaptor<ResolvedModelInvocation> captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());

    ResolvedModelInvocation captured = captor.getValue();
    assertThat(captured.deployment().id()).isEqualTo(PRIMARY_ID);
    assertThat(captured.request().decision()).isEqualTo(question);
  }

  @Test
  void invokeWithFallbackPropagatesDecisionToFallbackDeployment() {
    var question = createQuestion();
    var input = new FallbackInvocationExecutor.InvocationInput(
        ModelFunction.MODERATOR, primaryDeployment, "system", TIMEOUT, "user", null, question, null);
    when(fallbacks.findFallbackDeployments(ModelFunction.MODERATOR)).thenReturn(List.of(FALLBACK_ID));

    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenThrow(new IllegalStateException("primary failure"))
        .thenReturn(new ModelInvocationResult("fallback ok", "openrouter", "typesafe/jev-backup"));

    ModelInvocationResult result = executor.invokeWithFallback(input);

    assertThat(result.text()).isEqualTo("fallback ok");
    ArgumentCaptor<ResolvedModelInvocation> captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter, org.mockito.Mockito.times(2)).invoke(captor.capture());

    List<ResolvedModelInvocation> invocations = captor.getAllValues();
    assertThat(invocations.get(0).deployment().id()).isEqualTo(PRIMARY_ID);
    assertThat(invocations.get(0).request().decision()).isEqualTo(question);

    assertThat(invocations.get(1).deployment().id()).isEqualTo(FALLBACK_ID);
    assertThat(invocations.get(1).request().decision()).isEqualTo(question);
  }

  @Test
  void invokeWithFallbackWithoutDecisionLeavesRequestDecisionNull() {
    var input = new FallbackInvocationExecutor.InvocationInput(
        ModelFunction.MODERATOR, primaryDeployment, "system", TIMEOUT, "user", null);
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("ok", "openrouter", "typesafe/jev-1.13"));

    ModelInvocationResult result = executor.invokeWithFallback(input);

    assertThat(result.text()).isEqualTo("ok");
    ArgumentCaptor<ResolvedModelInvocation> captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());

    ResolvedModelInvocation captured = captor.getValue();
    assertThat(captured.request().decision()).isNull();
  }
}
