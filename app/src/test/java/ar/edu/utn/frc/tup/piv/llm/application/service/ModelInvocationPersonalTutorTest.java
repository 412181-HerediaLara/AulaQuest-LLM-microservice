package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El tutor de los alumnos prueba primero la key que activó un docente y, si
 * falla por lo que sea, sigue con la del sistema. */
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

  @Test
  void anInvalidAnswerOrAnyOtherFailureOfTheTeacherKeyAlsoFallsBack() {
    when(personalKeys.tutor(any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenThrow(new InvalidModelResponseException("vacía"))
        .thenThrow(new IllegalStateException("antes de llamar"));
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
