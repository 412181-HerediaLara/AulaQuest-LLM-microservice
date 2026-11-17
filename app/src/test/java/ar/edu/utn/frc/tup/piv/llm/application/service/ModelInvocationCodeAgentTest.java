package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The code agent runs the Tutor execution profile on its own chain, never on the Tutor's. */
class ModelInvocationCodeAgentTest {
  private static final CallerIdentity ACTOR = new CallerIdentity("practical-challenge-service", null, "req", "trace", false);
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final CandidateEligibilityService eligibility = mock(CandidateEligibilityService.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
  private final RoutingObservability observability = mock(RoutingObservability.class);
  private final ModelInvocationService service = ModelInvocationServiceTestFactory.create(configs, deployments,
      List.of(adapter), GatewayExecutor.disabled(),
      new TutorRoutingDependencies(chains, eligibility, observability));

  @Test
  void aFailingPrimaryFallsToTheBackupOfTheOwnChainAndTheAuditNamesTheCodeAgent() {
    var chain = candidates(2);
    arrange(ModelFunction.CODE_AGENT, chain);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenThrow(unavailable()).thenReturn(answer("B"));

    assertThat(service.invokeWithActor(ModelFunction.CODE_AGENT, "system", "question", Duration.ofSeconds(1), ACTOR).text())
        .isEqualTo("B");

    var calls = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter, times(2)).invoke(calls.capture());
    assertThat(calls.getAllValues()).extracting(call -> call.request().function())
        .containsOnly(ModelFunction.CODE_AGENT);
    assertThat(calls.getAllValues()).extracting(ResolvedModelInvocation::modelId)
        .containsExactly("model-A", "model-B");
    var audit = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingAuditTrail.class);
    verify(observability).record(audit.capture(), any());
    assertThat(audit.getValue().finish(ACTOR).summary().function()).isEqualTo(ModelFunction.CODE_AGENT);
    verify(chains, never()).loadRuntime(ModelFunction.TUTOR);
  }

  @Test
  void withoutACodeAgentRowTheTutorChainIsNeverConsulted() {
    when(chains.loadRuntime(ModelFunction.CODE_AGENT))
        .thenThrow(new FunctionModelNotAssignedException(ModelFunction.CODE_AGENT));
    arrange(ModelFunction.TUTOR, candidates(1));

    assertThatThrownBy(() -> invokeAssistant(ModelFunction.CODE_AGENT))
        .isInstanceOf(FunctionModelNotAssignedException.class)
        .hasMessage("La función code_agent no tiene modelo asignado");

    verify(chains, never()).loadRuntime(ModelFunction.TUTOR);
    verify(chains, never()).loadRuntime(org.mockito.ArgumentMatchers.eq(ModelFunction.TUTOR), any(UUID.class));
    verify(adapter, never()).invoke(any(ResolvedModelInvocation.class));
  }

  @Test
  void aDisabledOwnRowDisablesTheCodeAgentWithoutTouchingTheTutor() {
    when(chains.loadRuntime(ModelFunction.CODE_AGENT))
        .thenReturn(new RuntimeChain(ModelFunction.CODE_AGENT, false, List.of()));

    assertThatThrownBy(() -> invokeAssistant(ModelFunction.CODE_AGENT))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessage("La función code_agent está deshabilitada");

    verify(chains, never()).loadRuntime(ModelFunction.TUTOR);
    verify(adapter, never()).invoke(any(ResolvedModelInvocation.class));
  }

  @Test
  void theCourseRowReplacesTheGlobalOne() {
    UUID course = UUID.randomUUID();
    var courseChain = candidates(1);
    when(chains.loadRuntime(ModelFunction.CODE_AGENT, course))
        .thenReturn(new RuntimeChain(ModelFunction.CODE_AGENT, true, courseChain));
    when(eligibility.isEligible(courseChain.getFirst())).thenReturn(true);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("course"));

    var result = AiCallScope.with(new AiCallAttribution(AiCallDomain.ASSISTANT, course, UUID.randomUUID()),
        () -> invokeAssistant(ModelFunction.CODE_AGENT));

    assertThat(result.text()).isEqualTo("course");
    verify(chains, never()).loadRuntime(ModelFunction.CODE_AGENT);
  }

  @Test
  void aCourseWithoutAnOwnRowFallsToTheGlobalCodeAgentChain() {
    UUID course = UUID.randomUUID();
    arrange(ModelFunction.CODE_AGENT, candidates(1));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("global"));

    var result = AiCallScope.with(new AiCallAttribution(AiCallDomain.ASSISTANT, course, UUID.randomUUID()),
        () -> invokeAssistant(ModelFunction.CODE_AGENT));

    assertThat(result.text()).isEqualTo("global");
    verify(chains).loadRuntime(ModelFunction.CODE_AGENT, course);
  }

  @Test
  void withoutRoutingAnUnassignedCodeAgentFailsAsConfigurationAndNeverReadsTheTutor() {
    var plain = ModelInvocationServiceTestFactory.create(configs, deployments, adapter);
    when(configs.findConfiguration(ModelFunction.TUTOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    when(configs.findConfiguration(ModelFunction.CODE_AGENT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> plain.invoke(ModelFunction.CODE_AGENT, "system", "question", Duration.ofSeconds(1)))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessage("La función code_agent no tiene modelo asignado");

    verify(configs, never()).findConfiguration(ModelFunction.TUTOR);
  }

  @Test
  void theAssistantOnTheTutorLoadsOnlyTheTutorChain() {
    arrange(ModelFunction.TUTOR, candidates(1));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("tutor"));

    assertThat(invokeAssistant(ModelFunction.TUTOR).text()).isEqualTo("tutor");

    verify(chains).loadRuntime(ModelFunction.TUTOR);
    verify(chains, never()).loadRuntime(ModelFunction.CODE_AGENT);
  }

  @Test
  void theAssistantRejectsFunctionsOutsideTheTutorProfile() {
    assertThatThrownBy(() -> invokeAssistant(ModelFunction.EVALUATOR))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> invokeAssistant(null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void aCodeAgentCallThroughTheGenericEntryPointNeverUsesAPersonalTutorKey() {
    arrange(ModelFunction.CODE_AGENT, candidates(1));
    var personalKeys = mock(PersonalKeyRouting.class);
    when(personalKeys.tutor(any())).thenReturn(Optional.of(candidates(1).get(0)));
    service.setPersonalKeys(personalKeys);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("system"));

    assertThat(service.invoke(ModelFunction.CODE_AGENT, "system", "question", Duration.ofSeconds(1)).text())
        .isEqualTo("system");

    verify(chains).loadRuntime(ModelFunction.CODE_AGENT);
    verify(personalKeys, never()).tutor(any());
  }

  @Test
  void codeAgentPolicyOffMakesTheFunctionUnavailableWithoutInvokingItsChain() {
    arrange(ModelFunction.CODE_AGENT, candidates(1));
    usePolicy(FunctionMode.OFF);

    assertThatThrownBy(() -> invokeAssistantInCourse(ModelFunction.CODE_AGENT))
        .isInstanceOfSatisfying(FunctionUnavailableException.class,
            failure -> assertThat(failure.code()).isEqualTo("LLM_FUNCTION_OFF"));

    verify(adapter, never()).invoke(any(ResolvedModelInvocation.class));
  }

  @Test
  void codeAgentOrganizationPolicyUsesItsOwnConfiguredChain() {
    arrange(ModelFunction.CODE_AGENT, candidates(1));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("code agent"));
    usePolicy(FunctionMode.ORGANIZATION);

    assertThat(invokeAssistantInCourse(ModelFunction.CODE_AGENT).text()).isEqualTo("code agent");

    verify(chains).loadRuntime(ModelFunction.CODE_AGENT);
    verify(chains, never()).loadRuntime(ModelFunction.TUTOR);
  }

  @Test
  void assistantUsesTheActivatedTeacherKeyBeforeTheOrganization() {
    arrange(ModelFunction.CODE_AGENT, candidates(1));
    var teacher = candidates(2).getLast();
    when(eligibility.isEligible(teacher)).thenReturn(true);
    var routing = usePolicy(FunctionMode.TEACHER_KEY_ONLY);
    when(routing.inspect(org.mockito.ArgumentMatchers.eq(PersonalKeyUse.CODE_AGENT), any()))
        .thenReturn(new PersonalKeyRouting.KeyCheck(PersonalKeyRouting.KeyState.USABLE, teacher, null));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer("teacher"));
    assertThat(invokeAssistantInCourse(ModelFunction.CODE_AGENT).text()).isEqualTo("teacher");
    var calls = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(calls.capture());
    assertThat(calls.getValue().modelId()).isEqualTo(teacher.deployment().modelId());
  }

  @Test
  void rejectedTeacherKeyFallsBackToTheOrganizationWhenAllowed() {
    var system = candidates(1).getFirst();
    arrange(ModelFunction.CODE_AGENT, List.of(system));
    var teacher = candidates(2).getLast();
    when(eligibility.isEligible(teacher)).thenReturn(true);
    var routing = usePolicy(FunctionMode.TEACHER_KEY_ONLY, true);
    when(routing.inspect(org.mockito.ArgumentMatchers.eq(PersonalKeyUse.CODE_AGENT), any()))
        .thenReturn(new PersonalKeyRouting.KeyCheck(PersonalKeyRouting.KeyState.USABLE, teacher, null));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenThrow(new ProviderException("ACCESS_DENIED", "safe",
        null, ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED))).thenReturn(answer("organization"));
    assertThat(invokeAssistantInCourse(ModelFunction.CODE_AGENT).text()).isEqualTo("organization");
    var calls = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter, times(2)).invoke(calls.capture());
    assertThat(calls.getAllValues()).extracting(ResolvedModelInvocation::modelId)
        .containsExactly(teacher.deployment().modelId(), system.deployment().modelId());
  }

  @Test
  void assistantReportsTeacherKeyOnlyWhenNoTeacherKeyIsActive() {
    arrange(ModelFunction.CODE_AGENT, candidates(1));
    usePolicy(FunctionMode.TEACHER_KEY_ONLY);
    assertThatThrownBy(() -> invokeAssistantInCourse(ModelFunction.CODE_AGENT))
        .isInstanceOfSatisfying(ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException.class,
            failure -> assertThat(failure.code()).isEqualTo("LLM_FUNCTION_TEACHER_KEY_ONLY"));
    verify(adapter, never()).invoke(any(ResolvedModelInvocation.class));
  }

  private ModelInvocationResult invokeAssistantInCourse(ModelFunction function) {
    var attribution = new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, UUID.randomUUID());
    return AiCallScope.with(attribution, () -> invokeAssistant(function));
  }

  private PersonalKeyRouting usePolicy(FunctionMode mode) {
    return usePolicy(mode, false);
  }

  private PersonalKeyRouting usePolicy(FunctionMode mode, boolean fallback) {
    var policies = mock(FunctionPolicyPort.class);
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    Instant now = Instant.parse("2026-11-12T00:00:00Z");
    when(policies.find(ORG, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(new FunctionAvailabilityPolicy(
        ORG, ModelFunction.CODE_AGENT, mode, fallback, null, null, 72, null, 1, UUID.randomUUID(), now)));
    var context = new FunctionPolicyContext(policies, organizations, mock(FallbackSpendPort.class),
        mock(ModelDeploymentPort.class), Clock.fixed(now, ZoneOffset.UTC));
    var personalKeys = mock(PersonalKeyRouting.class);
    when(personalKeys.policies()).thenReturn(context);
    when(personalKeys.inspect(any(), any())).thenReturn(PersonalKeyRouting.KeyCheck.ABSENT);
    service.setPersonalKeys(personalKeys);
    return personalKeys;
  }

  private ModelInvocationResult invokeAssistant(ModelFunction function) {
    var conversation = new AssistantConversation(List.of(ChatMessage.system("rules"), ChatMessage.user("q")), List.of());
    return service.invokeAssistant(function, conversation, Duration.ofSeconds(1), null, ACTOR);
  }

  private void arrange(ModelFunction function, List<ModelCandidate> candidates) {
    when(chains.loadRuntime(function)).thenReturn(new RuntimeChain(function, true, candidates));
    for (var candidate : candidates) {
      when(eligibility.isEligible(candidate)).thenReturn(true);
    }
  }

  private static List<ModelCandidate> candidates(int amount) {
    return java.util.stream.IntStream.range(0, amount)
        .mapToObj(index -> new ModelCandidate(index, new ModelDeploymentSummary(UUID.randomUUID(), "fake",
            "model-" + (char) ('A' + index), "1", "ENABLED"), UUID.randomUUID()))
        .toList();
  }

  private static ModelInvocationResult answer(String text) {
    return new ModelInvocationResult(text, "fake", "model");
  }

  private static ProviderException unavailable() {
    return new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }
}
