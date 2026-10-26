package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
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
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El clasificador del tutor y el generador de prácticos prueban primero la key que activó un docente y, si falla,
 * siguen con la del sistema. */
class ModelInvocationPersonalFunctionTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final String PERSONAL_MODEL = "teacher-classifier";
  private static final String SYSTEM_MODEL = "platform-classifier";

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final PersonalKeyRouting personalKeys = mock(PersonalKeyRouting.class);
  private final UUID personalCredential = UUID.randomUUID();
  private final ModelCandidate personal = new ModelCandidate(0,
      new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", PERSONAL_MODEL, "1", "ENABLED"),
      personalCredential);
  private ModelInvocationService service;

  @BeforeEach
  void wire() {
    var system = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", SYSTEM_MODEL, "1", "ENABLED");
    when(configs.findConfiguration(ModelFunction.MODERATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(system.id(), true)));
    when(deployments.byId(system.id())).thenReturn(Optional.of(system));
    service = ModelInvocationServiceTestFactory.create(configs, deployments, adapter,
        new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), new GatewayUsageLog()));
    service.setPersonalKeys(personalKeys);
  }

  @Test
  void theClassifierUsesTheActivatedTeacherKeyFirstAndReportsItToTheEconomicGate() {
    when(personalKeys.resolve(eq(PersonalKeyUse.MODERATOR), any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer());

    assertThat(classify().text()).isEqualTo("{\"intent\":\"legitimate\"}");

    verify(adapter).invoke(callFor(PERSONAL_MODEL));
    verify(adapter, never()).invoke(callFor(SYSTEM_MODEL));
    assertThat(AiCallScope.with(tutorCall(), () -> service.hasPersonalKey(ModelFunction.MODERATOR))).isTrue();
  }

  @Test
  void aFailingTeacherKeyFallsBackToTheSystemClassifier() {
    when(personalKeys.resolve(eq(PersonalKeyUse.MODERATOR), any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenThrow(new InvalidModelResponseException("vacía"));
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(answer());

    assertThat(classify().text()).isEqualTo("{\"intent\":\"legitimate\"}");

    verify(adapter).invoke(callFor(PERSONAL_MODEL));
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  @Test
  void withoutAnActivationOnlyTheSystemClassifierRuns() {
    when(personalKeys.resolve(eq(PersonalKeyUse.MODERATOR), any())).thenReturn(Optional.empty());
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(answer());

    classify();

    verify(adapter).invoke(callFor(SYSTEM_MODEL));
    verify(adapter, never()).invoke(callFor(PERSONAL_MODEL));
    assertThat(AiCallScope.with(tutorCall(), () -> service.hasPersonalKey(ModelFunction.MODERATOR))).isFalse();
  }

  @Test
  void thePracticalGeneratorUsesTheActivatedKeyAndFallsBackToTheSystemModel() {
    var authoringModel = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", SYSTEM_MODEL, "1", "ENABLED");
    when(configs.findConfiguration(ModelFunction.AUTHORING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(authoringModel.id(), true)));
    when(deployments.byId(authoringModel.id())).thenReturn(Optional.of(authoringModel));
    when(personalKeys.resolve(eq(PersonalKeyUse.AUTHORING), any())).thenReturn(Optional.of(personal));
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenReturn(authoringAnswer())
        .thenThrow(new InvalidModelResponseException("vacía"));
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(authoringAnswer());

    assertThat(authoring().text()).isEqualTo("{\"files\":[]}");
    verify(adapter, never()).invoke(callFor(SYSTEM_MODEL));
    assertThat(authoring().text()).isEqualTo("{\"files\":[]}");
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
    verify(personalKeys, never()).resolve(eq(PersonalKeyUse.MODERATOR), any());
  }

  // B14: la corrección de intentos entra por invoke() con el dominio EVALUATOR y las claves de la rúbrica.
  @Test
  void theAttemptEvaluatorUsesTheTeacherKeyWithTheRubricKeysAndFallsBackToTheSameSystemModel() {
    var evaluatorModel = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", SYSTEM_MODEL, "1", "ENABLED");
    when(configs.findConfiguration(ModelFunction.EVALUATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(evaluatorModel.id(), true)));
    when(deployments.byId(evaluatorModel.id())).thenReturn(Optional.of(evaluatorModel));
    when(personalKeys.resolve(eq(PersonalKeyUse.EVALUATOR), any())).thenReturn(Optional.of(personal));
    String scores = "{\"clarity\":80,\"justification\":{\"clarity\":\"bien\"},\"confidence\":0.9}";
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenReturn(new ModelInvocationResult(scores, "fake", "m"))
        .thenThrow(new InvalidModelResponseException("vacía"));
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(new ModelInvocationResult(scores, "fake", "m"));

    assertThat(evaluate().text()).isEqualTo(scores);
    verify(adapter, never()).invoke(callFor(SYSTEM_MODEL));
    // La key del docente falla: sigue el mismo modelo con la credencial de la plataforma (D1).
    assertThat(evaluate().text()).isEqualTo(scores);
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  // Un JSON del evaluador cortado por el tope no se acepta tampoco con la key del docente: sigue el sistema.
  @Test
  void aTruncatedReplyWithTheTeacherKeyFallsBackToTheSystemModel() {
    var evaluatorModel = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", SYSTEM_MODEL, "1", "ENABLED");
    when(configs.findConfiguration(ModelFunction.EVALUATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(evaluatorModel.id(), true)));
    when(deployments.byId(evaluatorModel.id())).thenReturn(Optional.of(evaluatorModel));
    when(personalKeys.resolve(eq(PersonalKeyUse.EVALUATOR), any())).thenReturn(Optional.of(personal));
    String scores = "{\"clarity\":80,\"justification\":{\"clarity\":\"bien\"},\"confidence\":0.9}";
    when(adapter.invoke(callFor(PERSONAL_MODEL))).thenReturn(new ModelInvocationResult(scores, "fake", "m")
        .withCompletion(new ModelInvocationResult.Completion(
            ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun.FinishReason.LENGTH, null)));
    when(adapter.invoke(callFor(SYSTEM_MODEL))).thenReturn(new ModelInvocationResult(scores, "fake", "m"));

    assertThat(evaluate().truncated()).isFalse();
    verify(adapter).invoke(callFor(PERSONAL_MODEL));
    verify(adapter).invoke(callFor(SYSTEM_MODEL));
  }

  // B16: la calibración y el shadow corren bajo PLATFORM y por invokeEvaluator: nunca consultan la key personal.
  @Test
  void calibrationAndShadowNeverConsultThePersonalKey() {
    var evaluatorModel = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", SYSTEM_MODEL, "1", "ENABLED");
    when(configs.findConfiguration(ModelFunction.EVALUATOR))
        .thenReturn(Optional.of(new FunctionModelConfiguration(evaluatorModel.id(), true)));
    when(deployments.byId(evaluatorModel.id())).thenReturn(Optional.of(evaluatorModel));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("{\"clarity\":80,\"justification\":{\"clarity\":\"bien\"},\"confidence\":0.9}", "fake", "m"));

    AiCallScope.with(new AiCallAttribution(AiCallDomain.PLATFORM, null, null), () -> service.invokeEvaluator(
        ModelFunction.EVALUATOR, "s", "u", Duration.ofSeconds(1),
        new ModelInvocationService.EvaluatorInvocationOptions(java.util.List.of("clarity"), null, false)));

    verify(personalKeys, never()).resolve(any(), any());
  }

  @Test
  void thePersonalKeyOnlyPathNeverFallsBackToTheSystemModel() {
    var authoringModel = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", SYSTEM_MODEL, "1", "ENABLED");
    when(configs.findConfiguration(ModelFunction.AUTHORING))
        .thenReturn(Optional.of(new FunctionModelConfiguration(authoringModel.id(), true)));
    when(deployments.byId(authoringModel.id())).thenReturn(Optional.of(authoringModel));
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenReturn(authoringAnswer());
    var call = new AiCallAttribution(AiCallDomain.AUTHORING, COURSE, UUID.randomUUID());

    when(personalKeys.resolve(eq(PersonalKeyUse.AUTHORING), any())).thenReturn(Optional.empty());
    assertThat(AiCallScope.with(call, () -> service.invokeWithPersonalKeyOnly(
        ModelFunction.AUTHORING, "s", "u", Duration.ofSeconds(1)))).isEmpty();
    when(personalKeys.resolve(eq(PersonalKeyUse.AUTHORING), any())).thenReturn(Optional.of(personal));
    assertThat(AiCallScope.with(call, () -> service.invokeWithPersonalKeyOnly(
        ModelFunction.AUTHORING, "s", "u", Duration.ofSeconds(1)))).isPresent();
    assertThat(AiCallScope.with(call, () -> service.invokeWithPersonalKeyOnly(
        ModelFunction.TUTOR, "s", "u", Duration.ofSeconds(1)))).isEmpty();
    verify(adapter, never()).invoke(callFor(SYSTEM_MODEL));
  }

  @Test
  void onlyTheTutorAndTheClassifierHaveAPersonalKeyStageInTheEconomicGate() {
    for (ModelFunction function : new ModelFunction[] {ModelFunction.EMBEDDING, ModelFunction.EVALUATOR,
        ModelFunction.AGENT, ModelFunction.GENERATOR}) {
      assertThat(service.hasPersonalKey(function)).as(function.name()).isFalse();
    }
    verify(personalKeys, never()).resolve(any(), any());
  }

  private ModelInvocationResult classify() {
    return AiCallScope.with(tutorCall(),
        () -> service.invoke(ModelFunction.MODERATOR, "clasificá", "mensaje", Duration.ofSeconds(1)));
  }

  private ModelInvocationResult evaluate() {
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.EVALUATOR, COURSE, UUID.randomUUID()),
        () -> service.invoke(ModelFunction.EVALUATOR, "sistema", "intento", Duration.ofSeconds(1),
            java.util.List.of("clarity")));
  }

  private ModelInvocationResult authoring() {
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.AUTHORING, COURSE, UUID.randomUUID()),
        () -> service.invoke(ModelFunction.AUTHORING, "sistema", "pedido", Duration.ofSeconds(1)));
  }

  private static ModelInvocationResult authoringAnswer() {
    return new ModelInvocationResult("{\"files\":[]}", "fake", "model");
  }

  private static AiCallAttribution tutorCall() {
    return new AiCallAttribution(AiCallDomain.TUTOR, COURSE, UUID.randomUUID());
  }

  private static ModelInvocationResult answer() {
    return new ModelInvocationResult("{\"intent\":\"legitimate\"}", "fake", "model");
  }

  private static ResolvedModelInvocation callFor(String model) {
    return argThat(call -> call != null && model.equals(call.modelId()));
  }
}
