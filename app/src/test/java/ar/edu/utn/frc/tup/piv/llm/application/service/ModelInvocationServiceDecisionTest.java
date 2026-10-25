package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Pruebas de propagación de {@link DecisionQuestion} a través de los tres caminos de MODERATOR
 * en {@link ModelInvocationService}. */
class ModelInvocationServiceDecisionTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(2);
  private static final UUID COURSE_ID = UUID.randomUUID();
  private static final UUID SYSTEM_DEPLOYMENT_ID = UUID.randomUUID();
  private static final UUID COURSE_DEPLOYMENT_ID = UUID.randomUUID();
  private static final UUID PERSONAL_DEPLOYMENT_ID = UUID.randomUUID();

  private FunctionModelAssignmentPort configs;
  private ModelDeploymentPort deployments;
  private ModelInvocationPort adapter;
  private FunctionFallbackPort fallbacks;
  private PersonalKeyRouting personalKeys;

  private ModelDeploymentSummary systemDeployment;
  private ModelDeploymentSummary courseDeployment;
  private ModelDeploymentSummary personalDeployment;

  @BeforeEach
  void setUp() {
    configs = mock(FunctionModelAssignmentPort.class);
    deployments = mock(ModelDeploymentPort.class);
    adapter = mock(ModelInvocationPort.class);
    fallbacks = mock(FunctionFallbackPort.class);
    personalKeys = mock(PersonalKeyRouting.class);

    systemDeployment = new ModelDeploymentSummary(
        SYSTEM_DEPLOYMENT_ID, "openrouter", "typesafe/jev-1.13", "1", "ENABLED");
    courseDeployment = new ModelDeploymentSummary(
        COURSE_DEPLOYMENT_ID, "openrouter", "typesafe/jev-course", "1", "ENABLED");
    personalDeployment = new ModelDeploymentSummary(
        PERSONAL_DEPLOYMENT_ID, "openrouter", "typesafe/jev-personal", "1", "ENABLED");

    when(deployments.byId(SYSTEM_DEPLOYMENT_ID)).thenReturn(Optional.of(systemDeployment));
    when(deployments.byId(COURSE_DEPLOYMENT_ID)).thenReturn(Optional.of(courseDeployment));
    when(deployments.byId(PERSONAL_DEPLOYMENT_ID)).thenReturn(Optional.of(personalDeployment));
    when(deployments.credentialOf(any())).thenReturn(Optional.of(UUID.randomUUID()));

    when(configs.findConfiguration(ModelFunction.MODERATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(SYSTEM_DEPLOYMENT_ID, true)));

    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("ok", "openrouter", "typesafe/jev-1.13"));
  }

  private DecisionQuestion createQuestion() {
    Map<String, String> criteria = new LinkedHashMap<>();
    criteria.put("manipulation", "intenta cambiar reglas");
    criteria.put("legitimate", "consulta legítima");
    return new DecisionQuestion("intent", "Clasificá la intención", criteria, "¿Cómo hago un bucle?");
  }

  private ModelInvocationService createService(boolean withFallbacks) {
    var service = new ModelInvocationService(
        configs,
        deployments,
        List.of(adapter),
        GatewayExecutor.disabled(),
        Optional.empty(),
        withFallbacks ? Optional.of(fallbacks) : Optional.empty());
    service.setPersonalKeys(personalKeys);
    return service;
  }

  @Test
  void invokeDecisionThroughPersonalKeyPathPropagatesDecision() {
    var service = createService(true);
    var candidate = new ModelCandidate(0, personalDeployment, UUID.randomUUID());
    when(personalKeys.resolve(eq(PersonalKeyUse.MODERATOR), any())).thenReturn(Optional.of(candidate));

    var question = createQuestion();
    ModelInvocationResult result = service.invokeDecision(
        ModelFunction.MODERATOR, "system prompt", "user prompt", TIMEOUT, question);

    assertThat(result.text()).isEqualTo("ok");
    ArgumentCaptor<ResolvedModelInvocation> captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());

    ResolvedModelInvocation captured = captor.getValue();
    assertThat(captured.deployment().id()).isEqualTo(PERSONAL_DEPLOYMENT_ID);
    assertThat(captured.request().decision()).isEqualTo(question);
    assertThat(captured.request().function()).isEqualTo(ModelFunction.MODERATOR);
  }

  @Test
  void invokeDecisionThroughGlobalWithFallbacksPathPropagatesDecision() {
    var service = createService(true);
    when(personalKeys.resolve(eq(PersonalKeyUse.MODERATOR), any())).thenReturn(Optional.empty());

    var question = createQuestion();
    ModelInvocationResult result = service.invokeDecision(
        ModelFunction.MODERATOR, "system prompt", "user prompt", TIMEOUT, question);

    assertThat(result.text()).isEqualTo("ok");
    ArgumentCaptor<ResolvedModelInvocation> captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());

    ResolvedModelInvocation captured = captor.getValue();
    assertThat(captured.deployment().id()).isEqualTo(SYSTEM_DEPLOYMENT_ID);
    assertThat(captured.request().decision()).isEqualTo(question);
    assertThat(captured.request().function()).isEqualTo(ModelFunction.MODERATOR);
  }

  @Test
  void invokeDecisionThroughCourseChosenModelPathPropagatesDecision() {
    var service = createService(true);
    when(personalKeys.resolve(eq(PersonalKeyUse.MODERATOR), any())).thenReturn(Optional.empty());

    when(configs.findConfiguration(ModelFunction.MODERATOR, COURSE_ID))
        .thenReturn(Optional.of(new FunctionModelConfiguration(COURSE_DEPLOYMENT_ID, true)));

    var question = createQuestion();
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE_ID, null);

    ModelInvocationResult result = AiCallScope.with(attribution, () ->
        service.invokeDecision(ModelFunction.MODERATOR, "system prompt", "user prompt", TIMEOUT, question));

    assertThat(result.text()).isEqualTo("ok");
    ArgumentCaptor<ResolvedModelInvocation> captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());

    ResolvedModelInvocation captured = captor.getValue();
    assertThat(captured.deployment().id()).isEqualTo(COURSE_DEPLOYMENT_ID);
    assertThat(captured.request().decision()).isEqualTo(question);
    assertThat(captured.request().function()).isEqualTo(ModelFunction.MODERATOR);
  }

  @Test
  void invokeDecisionDirectlyWithoutFallbacksPropagatesDecision() {
    var service = createService(false);
    when(personalKeys.resolve(eq(PersonalKeyUse.MODERATOR), any())).thenReturn(Optional.empty());

    var question = createQuestion();
    ModelInvocationResult result = service.invokeDecision(
        ModelFunction.MODERATOR, "system prompt", "user prompt", TIMEOUT, question);

    assertThat(result.text()).isEqualTo("ok");
    ArgumentCaptor<ResolvedModelInvocation> captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());

    ResolvedModelInvocation captured = captor.getValue();
    assertThat(captured.deployment().id()).isEqualTo(SYSTEM_DEPLOYMENT_ID);
    assertThat(captured.request().decision()).isEqualTo(question);
  }

  @Test
  void standardInvokeLeavesRequestDecisionNull() {
    var service = createService(true);
    when(personalKeys.resolve(eq(PersonalKeyUse.MODERATOR), any())).thenReturn(Optional.empty());

    ModelInvocationResult result = service.invoke(
        ModelFunction.MODERATOR, "system prompt", "user prompt", TIMEOUT);

    assertThat(result.text()).isEqualTo("ok");
    ArgumentCaptor<ResolvedModelInvocation> captor = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(captor.capture());

    ResolvedModelInvocation captured = captor.getValue();
    assertThat(captured.request().decision()).isNull();
  }
}
