package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderDispatchScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** El tutor prueba la key del docente y conserva solo los fallbacks seguros. */
class ModelInvocationPersonalTutorTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final String PERSONAL_MODEL = "teacher-model";
  private static final String SYSTEM_MODEL = "platform-model";

  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final CandidateEligibilityService eligibility = mock(CandidateEligibilityService.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final PersonalKeyRouting personalKeys = mock(PersonalKeyRouting.class);
  private final ModelCandidateChainPort.ModelCandidate personal = candidate("openai-compatible", PERSONAL_MODEL);
  private final ModelCandidateChainPort.ModelCandidate system = candidate("openai-compatible", SYSTEM_MODEL);
  private ModelInvocationService service;

  @BeforeEach
  void wire() {
    when(chains.loadRuntime(ModelFunction.TUTOR, COURSE)).thenReturn(
        new ModelCandidateChainPort.RuntimeChain(ModelFunction.TUTOR, true, List.of(system)));
    when(eligibility.isEligible(any())).thenReturn(true);
    service = ModelInvocationServiceTestFactory.create(mock(FunctionModelConfigRepository.class),
        mock(ModelDeploymentRepository.class), List.of(adapter),
        new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), new GatewayUsageLog()), chains,
        eligibility);
    service.setPersonalKeys(personalKeys);
  }

  @Test
  void theStudentTutorUsesTheActivatedTeacherKeyFirst() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer());

    assertThat(invoke(AiCallDomain.TUTOR).text()).isEqualTo("respuesta");

    verify(adapter).invoke(callFor(PERSONAL_MODEL));
    verify(adapter, never()).invoke(callFor(SYSTEM_MODEL));
  }

  @Test
  void aRejectedTeacherKeyFallsBackToTheSystemTutorEvenWithTheSameProtocol() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenThrow(new ProviderException("ACCESS_DENIED", "safe", null,
        ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED)));
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(answer());

    assertThat(invoke(AiCallDomain.TUTOR).text()).isEqualTo("respuesta");

    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  @ParameterizedTest
  @EnumSource(value = ProviderFailureCategory.class, names = {"TIMEOUT", "TRANSPORT_FAILURE", "UNKNOWN"})
  void anUncertainPersonalDispatchNeverInvokesTheSystemKey(ProviderFailureCategory category) {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenThrow(new ProviderException("synthetic", "safe", null,
        ProviderFailure.of(category)));
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(answer());

    assertThatThrownBy(() -> invoke(AiCallDomain.TUTOR)).isInstanceOf(RuntimeException.class);

    verify(adapter).invoke(callFor(PERSONAL_MODEL));
    verify(adapter, never()).invoke(callFor(SYSTEM_MODEL));
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void aTimeoutProvenToPrecedeDispatchStillAllowsTheSystemFallback() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenAnswer(call -> {
      ProviderDispatchScope.mark(ProviderDispatchScope.Stage.PREPARING);
      throw new ProviderException("synthetic", "safe", null, ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    });
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(answer());

    assertThat(invoke(AiCallDomain.TUTOR).text()).isEqualTo("respuesta");
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  @Test
  void explicitPersonalQuotaExhaustionAllowsAnEconomicallyControlledSystemFallback() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenThrow(new ProviderException("synthetic", "safe", null,
        new ProviderFailure(ProviderFailureCategory.CAPACITY_LIMITED, 429, true)));
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(answer());

    assertThat(invoke(AiCallDomain.TUTOR).text()).isEqualTo("respuesta");
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  @Test
  void concurrentPreparationAndUncertainDispatchKeepTheirOwnScopesAndFallbackDecisions() throws Exception {
    UUID safeStudent = UUID.randomUUID();
    UUID uncertainStudent = UUID.randomUUID();
    var entered = new CountDownLatch(2);
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenAnswer(call -> {
      boolean preparing = safeStudent.equals(AiCallScope.current().userId());
      ProviderDispatchScope.mark(preparing ? ProviderDispatchScope.Stage.PREPARING : ProviderDispatchScope.Stage.ENTERED);
      entered.countDown();
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      throw new ProviderException("synthetic", "safe", null,
          ProviderFailure.of(preparing ? ProviderFailureCategory.TIMEOUT : ProviderFailureCategory.TRANSPORT_FAILURE));
    });
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenAnswer(call -> {
      assertThat(AiCallScope.current().userId()).isEqualTo(safeStudent);
      return answer();
    });
    try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
      var safe = callers.submit(() -> concurrentInvocation(safeStudent));
      var uncertain = callers.submit(() -> concurrentInvocation(uncertainStudent));
      assertThat(safe.get(15, TimeUnit.SECONDS)).isEqualTo("respuesta");
      assertThat(uncertain.get(15, TimeUnit.SECONDS)).isEqualTo("uncertain");
    }
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  private String concurrentInvocation(UUID student) {
    try {
      return AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, student),
          () -> service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(10))).text();
    } catch (RuntimeException uncertain) {
      return "uncertain";
    } finally {
      assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
    }
  }

  @Test
  void anInvalidAnswerOrAPreDispatchFailureOfTheTeacherKeyAlsoFallsBack() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenThrow(new InvalidModelResponseException("vacía"))
        .thenAnswer(call -> {
          ProviderDispatchScope.mark(ProviderDispatchScope.Stage.PREPARING);
          throw new IllegalStateException("antes de llamar");
        });
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(answer());

    assertThat(invoke(AiCallDomain.TUTOR).text()).isEqualTo("respuesta");
    assertThat(invoke(AiCallDomain.TUTOR).text()).isEqualTo("respuesta");
  }

  @Test
  void anIneligibleTeacherKeyIsSkipped() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(eligibility.isEligible(personal)).thenReturn(false);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer());

    invoke(AiCallDomain.TUTOR);

    verify(adapter, never()).invoke(callFor(PERSONAL_MODEL));
  }

  @Test
  void withoutAnActivationOnlyTheSystemChainRuns() {
    when(personalKeys.tutor(any())).thenReturn(Optional.empty());
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer());

    invoke(AiCallDomain.AGENT);

    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  // D7: el @agente tiene su key propia; con la función TUTOR heredada igual se enruta por el dominio.
  @Test
  void theAgentUsesItsOwnTeacherKeyEvenWhenItInheritsTheTutorFunctionAndNeverTheTutorKey() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(candidate("openai-compatible", "tutor-key-model")));
    when(personalKeys.resolve(eq(PersonalKeyUse.AGENT), any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer());

    assertThat(invoke(AiCallDomain.AGENT).text()).isEqualTo("respuesta");

    verify(adapter).invoke(callFor(PERSONAL_MODEL));
    verify(adapter, never()).invoke(callFor("tutor-key-model"));
    verify(adapter, never()).invoke(callFor(SYSTEM_MODEL));
  }

  @Test
  void aFailingAgentKeyFallsBackToTheSystemChain() {
    when(personalKeys.resolve(eq(PersonalKeyUse.AGENT), any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenThrow(new InvalidModelResponseException("vacía"));
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(answer());

    assertThat(invoke(AiCallDomain.AGENT).text()).isEqualTo("respuesta");

    verify(adapter).invoke(callFor(PERSONAL_MODEL));
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  @Test
  void theAgentKeyIsNotUsedByTheStudentTutor() {
    when(personalKeys.resolve(eq(PersonalKeyUse.AGENT), any())).thenReturn(Optional.of(personal));
    when(personalKeys.tutor(any())).thenReturn(Optional.empty());
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer());

    invoke(AiCallDomain.TUTOR);

    verify(adapter).invoke(callFor(SYSTEM_MODEL));
    verify(adapter, never()).invoke(callFor(PERSONAL_MODEL));
  }

  // El chat 1 a 1 del agente va siempre con la key del sistema, aunque el
  // curso tenga activas la key del agente y la del tutor.
  @Test
  void theAgentChatUsesTheSystemChainEvenWithTeacherKeysActive() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(candidate("openai-compatible", "tutor-key-model")));
    when(personalKeys.resolve(eq(PersonalKeyUse.AGENT), any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer());

    var result = AiCallScope.with(new AiCallAttribution(AiCallDomain.AGENT, COURSE, UUID.randomUUID()),
        () -> service.invokeWithSystemKey(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(2), null));

    assertThat(result.text()).isEqualTo("respuesta");
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
    verify(adapter, never()).invoke(callFor(PERSONAL_MODEL));
    verify(adapter, never()).invoke(callFor("tutor-key-model"));
  }

  private ModelInvocationResult invoke(AiCallDomain domain) {
    return AiCallScope.with(new AiCallAttribution(domain, COURSE, UUID.randomUUID()),
        () -> service.invoke(ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(2)));
  }

  private static ModelCandidateChainPort.ModelCandidate candidate(String provider, String model) {
    return new ModelCandidateChainPort.ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), provider, model, "1", "ENABLED"), UUID.randomUUID());
  }

  private static ModelInvocationResult answer() {
    return new ModelInvocationResult("respuesta", "fake", "model");
  }

  private static ResolvedModelInvocation callFor(String model) {
    return argThat(call -> call != null && model.equals(call.modelId()));
  }
}
