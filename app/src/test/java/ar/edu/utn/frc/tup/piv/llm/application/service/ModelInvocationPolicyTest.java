package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Key;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallLogWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Lo que pasa en la llamada cuando hay política (MODERATOR, función plana con key del docente): qué código sale
 * por cada motivo, cuándo cae a la organización y cómo se cobra el tope de respaldo. */
class ModelInvocationPolicyTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");

  private final AtomicReference<String> served = new AtomicReference<>();
  private final AtomicReference<UUID> servedCredential = new AtomicReference<>();
  private final List<AiCallEntry> logged = new java.util.ArrayList<>();
  private final FunctionPolicyPort policies = mock(FunctionPolicyPort.class);
  private final FallbackSpendPort spend = mock(FallbackSpendPort.class);
  private boolean personalFails;
  private UUID deploymentId;

  private ModelInvocationService service(Key key) {
    var adapter = mock(ModelInvocationPort.class);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenAnswer(call -> {
      ResolvedModelInvocation invocation = call.getArgument(0);
      servedCredential.set(invocation.credentialId());
      if (personalFails && PolicyTruthTable.PERSONAL_MODEL.equals(invocation.modelId())) {
        throw new InvalidModelResponseException("vacía");
      }
      served.set(invocation.modelId());
      return new ModelInvocationResult("{\"intent\":\"legitimate\"}", "fake", invocation.modelId());
    });
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", PolicyTruthTable.ORG_MODEL, "1",
        "ENABLED");
    deploymentId = org.id();
    var deployments = mock(ModelDeploymentPort.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var configs = mock(FunctionModelAssignmentPort.class);
    var config = new FunctionModelConfiguration(org.id(), true);
    when(configs.findConfiguration(ModelFunction.MODERATOR)).thenReturn(Optional.of(config));
    when(configs.findConfiguration(ModelFunction.MODERATOR, COURSE)).thenReturn(Optional.of(config));
    AiCallLogPort port = new AiCallLogPort() {
      @Override
      public void save(AiCallEntry entry) {
        logged.add(entry);
      }

      @Override
      public List<AiDailyUsage> successfulUsageSince(Instant since) {
        return List.of();
      }
    };
    var usageLog = new GatewayUsageLog(null, new AiCallCostCalculator(new GatewayProperties(),
        (AiModelPricePort) null, (ProviderAvailabilityPort) null), AiCallLogWriter.synchronous(port), null);
    var service = ModelInvocationServiceTestFactory.create(configs, deployments, List.of(adapter),
        new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), usageLog));
    var routing = PolicyTruthTable.routing(key, PersonalKeyUse.MODERATOR, COURSE);
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    routing.setPolicies(new FunctionPolicyContext(policies, organizations, spend, deployments,
        Clock.fixed(NOW, ZoneOffset.UTC)));
    service.setPersonalKeys(routing);
    return service;
  }

  private void policy(FunctionMode mode, boolean fallback, BigDecimal cap) {
    when(policies.find(ORG, ModelFunction.MODERATOR)).thenReturn(Optional.of(new FunctionAvailabilityPolicy(ORG,
        ModelFunction.MODERATOR, mode, fallback, cap, cap == null ? null : FallbackCapPeriod.MONTH, 72, null, 1, ACTOR,
        NOW)));
  }

  private ModelInvocationResult invoke(ModelInvocationService service) {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, UUID.randomUUID());
    return AiCallScope.with(attribution,
        () -> service.invoke(ModelFunction.MODERATOR, "sistema", "pedido", Duration.ofSeconds(1)));
  }

  private RoutingReason lastLoggedReason() {
    return logged.get(logged.size() - 1).call().routingReason();
  }

  private String codeOf(ModelInvocationService service) {
    var failure = org.junit.jupiter.api.Assertions.assertThrows(CodedException.class, () -> invoke(service));
    assertThat(served.get()).as("una función cortada no llama a ningún modelo").isNull();
    return failure.code();
  }

  @Test
  void agentOffStopsStudentKeyBeforeResolvingDeployment() {
    when(policies.find(ORG, ModelFunction.AGENT)).thenReturn(Optional.of(new FunctionAvailabilityPolicy(ORG,
        ModelFunction.AGENT, FunctionMode.OFF, true, null, null, 72, null, 1, ACTOR, NOW)));
    var service = service(Key.ABSENT);
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, COURSE, UUID.randomUUID());
    var student = new ModelInvocationService.StudentCall(UUID.randomUUID(), UUID.randomUUID());

    var failure = org.junit.jupiter.api.Assertions.assertThrows(CodedException.class, () -> AiCallScope.with(
        attribution, () -> service.invokeAgentWithStudentKey(ModelFunction.AGENT,
            new ModelInvocationService.AgentPrompt("s", "p", Duration.ofSeconds(1)), student)));

    assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_FUNCTION_OFF);
    assertThat(served.get()).isNull();
  }

  @Test
  void agentEnabledStillInvokesStudentDeployment() {
    var service = service(Key.ABSENT);
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, COURSE, UUID.randomUUID());
    var student = new ModelInvocationService.StudentCall(UUID.randomUUID(), deploymentId);

    var result = AiCallScope.with(attribution,
        () -> service.invokeAgentWithStudentKey(ModelFunction.AGENT,
            new ModelInvocationService.AgentPrompt("s", "p", Duration.ofSeconds(1)), student));
    assertThat(result).isNotNull();
    assertThat(served.get()).isEqualTo(PolicyTruthTable.ORG_MODEL);
    assertThat(servedCredential.get()).isEqualTo(student.credentialId());
  }

  @Test
  void offStopsTheFunctionEvenWithAUsableTeacherKey() {
    policy(FunctionMode.OFF, true, null);

    assertThat(codeOf(service(Key.PRESENT))).isEqualTo(CatalogCodes.LLM_FUNCTION_OFF);
  }

  @Test
  void teacherKeyOnlyWithoutAnActivationRequiresTheTeacherKey() {
    policy(FunctionMode.TEACHER_KEY_ONLY, true, null);

    assertThat(codeOf(service(Key.ABSENT))).isEqualTo(CatalogCodes.LLM_FUNCTION_REQUIRES_TEACHER_KEY);
  }

  @Test
  void aSuspendedKeyWithoutFallbackStopsTheFunctionWithTheTeacherKeyCode() {
    policy(FunctionMode.ORGANIZATION, false, null);

    assertThat(codeOf(service(Key.SUSPENDED))).isEqualTo(CatalogCodes.LLM_TEACHER_KEY_UNAVAILABLE);
  }

  @Test
  void aKeyThatFailsTheCallWithoutFallbackStopsInsteadOfFallingToTheOrganization() {
    policy(FunctionMode.ORGANIZATION, false, null);
    personalFails = true;

    assertThat(codeOf(service(Key.PRESENT))).isEqualTo(CatalogCodes.LLM_TEACHER_KEY_UNAVAILABLE);
  }

  @Test
  void aKeyThatFailsTheCallFallsToTheOrganizationWhenFallbackIsEnabledAndSaysSo() {
    policy(FunctionMode.ORGANIZATION, true, null);
    personalFails = true;

    invoke(service(Key.PRESENT));

    assertThat(served.get()).isEqualTo(PolicyTruthTable.ORG_MODEL);
    assertThat(lastLoggedReason()).isEqualTo(RoutingReason.ORG_FALLBACK);
  }

  @Test
  void aWorkingTeacherKeyIsLoggedAsPersonalAndTheOrganizationAsOrg() {
    policy(FunctionMode.ORGANIZATION, true, null);

    invoke(service(Key.PRESENT));
    assertThat(served.get()).isEqualTo(PolicyTruthTable.PERSONAL_MODEL);
    assertThat(lastLoggedReason()).isEqualTo(RoutingReason.PERSONAL);

    served.set(null);
    invoke(service(Key.ABSENT));
    assertThat(served.get()).isEqualTo(PolicyTruthTable.ORG_MODEL);
    assertThat(lastLoggedReason()).isEqualTo(RoutingReason.ORG);
    verify(spend, never()).reserve(any(), any(), any());
  }

  @Test
  void aCappedFallbackReservesBeforeCallingAndSettlesAfterwards() {
    var cap = new BigDecimal("5.00");
    policy(FunctionMode.ORGANIZATION, true, cap);
    when(spend.available(any(), eq(cap))).thenReturn(new BigDecimal("2.00"));
    when(spend.reserve(any(), eq(cap), any())).thenReturn(true);
    personalFails = true;

    invoke(service(Key.PRESENT));

    assertThat(served.get()).isEqualTo(PolicyTruthTable.ORG_MODEL);
    verify(spend).reserve(any(), eq(cap), any());
    verify(spend).settle(any(), any(), any());
    verify(spend, never()).release(any(), any());
  }

  @Test
  void aReservationThatDoesNotFitStopsTheCallWithTheFallbackCapCode() {
    var cap = new BigDecimal("5.00");
    policy(FunctionMode.ORGANIZATION, true, cap);
    when(spend.available(any(), eq(cap))).thenReturn(new BigDecimal("0.01"));
    when(spend.reserve(any(), eq(cap), any())).thenReturn(false);
    personalFails = true;

    assertThatThrownBy(() -> invoke(service(Key.PRESENT))).isInstanceOf(CodedException.class)
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_FALLBACK_CAP_REACHED);
    assertThat(served.get()).isNull();
  }

  @Test
  void aFailedOrganizationCallReleasesTheReservationWithoutChargingIt() {
    var cap = new BigDecimal("5.00");
    policy(FunctionMode.ORGANIZATION, true, cap);
    when(spend.available(any(), eq(cap))).thenReturn(new BigDecimal("2.00"));
    when(spend.reserve(any(), eq(cap), any())).thenReturn(true);
    personalFails = true;
    // La organización también falla: la llamada no generó, así que lo reservado se devuelve.
    var failing = mock(ModelInvocationPort.class);
    when(failing.invoke(any(ResolvedModelInvocation.class))).thenThrow(new InvalidModelResponseException("vacía"));
    var deployments = mock(ModelDeploymentPort.class);
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", PolicyTruthTable.ORG_MODEL, "1",
        "ENABLED");
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var configs = mock(FunctionModelAssignmentPort.class);
    var config = new FunctionModelConfiguration(org.id(), true);
    when(configs.findConfiguration(ModelFunction.MODERATOR)).thenReturn(Optional.of(config));
    when(configs.findConfiguration(ModelFunction.MODERATOR, COURSE)).thenReturn(Optional.of(config));
    var broken = ModelInvocationServiceTestFactory.create(configs, deployments, List.of(failing),
        new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), new GatewayUsageLog()));
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    var routing = PolicyTruthTable.routing(Key.SUSPENDED, PersonalKeyUse.MODERATOR, COURSE);
    routing.setPolicies(new FunctionPolicyContext(policies, organizations, spend, deployments,
        Clock.fixed(NOW, ZoneOffset.UTC)));
    broken.setPersonalKeys(routing);

    assertThatThrownBy(() -> invoke(broken)).isInstanceOf(RuntimeException.class);

    verify(spend).release(any(), any());
    verify(spend, never()).settle(any(), any(), any());
  }
}
