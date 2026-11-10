package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * AC-13: Verificación de RealCalibrationExecutor para corridas con curso sin IA
 * (NO_AI y UNKNOWN) → 0 invocaciones del proveedor y fallo AI_DISABLED;
 * corridas institucionales (courseId == null) sin cambios.
 */
class RealCalibrationExecutorAiDisabledTest {
  private static final ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext SCOPE = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding boundOrganization;

  @org.junit.jupiter.api.BeforeEach
  void bindInstitutionalOrganization() {
    boundOrganization = SCOPE.bindOrganization(ORG);
  }

  @org.junit.jupiter.api.AfterEach
  void unbindInstitutionalOrganization() {
    boundOrganization.close();
  }


  private final ObjectMapper json = new ObjectMapper();
  private final CalibrationRunExecutionPort runs = mock(CalibrationRunExecutionPort.class);
  private final CalibrationCredentialPort usage = mock(CalibrationCredentialPort.class);
  private final CalibrationProviderPort provider = mock(CalibrationProviderPort.class);
  private final CalibrationResultPublisher publisher = mock(CalibrationResultPublisher.class);
  private final CalibratedEvaluatorPromotion promotion = mock(CalibratedEvaluatorPromotion.class);
  private final CalibrationEvaluatorSkillsPort skills = mock(CalibrationEvaluatorSkillsPort.class);
  private final GatewayBudgetPort budget = mock(GatewayBudgetPort.class);
  private static final UUID ORG = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");

  private Par14Thresholds configuredThresholds(UUID courseId) {
    var owners = mock(CourseOrganizationQueryPort.class);
    if (courseId != null) {
      when(owners.find(courseId)).thenReturn(Optional.of(ORG));
    }
    var limits = new Par14Thresholds(null, owners, SCOPE);
    try {
      var configured = json.readTree("{\"average\":5,\"dimension\":10}");
      limits.update(ORG, configured, 1L);
      if (courseId != null) {
        limits.update(ORG, configured, 1L);
      }
    } catch (Exception invalidFixture) {
      throw new IllegalStateException(invalidFixture);
    }
    return limits;
  }

  private RealCalibrationExecutor createExecutor(CourseAiGuard guard, UUID courseId) {
    var dependencies = new CalibrationExecutorDependencies(
        json, new CalibrationInferencePolicy(2048), skills, budget,
        configuredThresholds(courseId));
    return new RealCalibrationExecutor(
        runs, usage, provider, dependencies, publisher, promotion, guard);
  }

  private CalibrationRunExecution buildExecution(UUID runId, UUID courseId, String stage) {
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    var weights = new EnumMap<Dimension, Integer>(Dimension.class);
    for (var dimension : Dimension.values()) {
      weights.put(dimension, 20);
    }
    var scores = new EnumMap<Dimension, Integer>(Dimension.class);
    for (var dimension : Dimension.values()) {
      scores.put(dimension, 85);
    }

    var aCase = new CalibrationRunExecution.CalibrationCase(
        UUID.randomUUID(),
        json.createObjectNode().put("role", "STUDENT"),
        json.createObjectNode().put("topic", "colas"),
        scores,
        null);

    return new CalibrationRunExecution(
        new CalibrationRunExecution.RunContext(
            new CalibrationRunExecution.CalibrationRun(runId, courseId, stage),
            new CalibrationRunExecution.CalibrationDeployment(
                deploymentId, credentialId, "openai-compatible", "gpt-4o-mini")),
        new CalibrationRunExecution.Content(
            "Rubrica de prueba", "DEFAULT_INSTITUTIONAL", null, List.of(), List.of(aCase)),
        new CalibrationRunExecution.Scoring(weights, null),
        new CalibrationRunExecution.Inference(42L));
  }

  private void setupActiveProviderAndCredential(CalibrationRunExecution execution) {
    UUID credentialId = execution.run().deployment().credentialId();
    when(usage.get(credentialId)).thenReturn(Optional.of(new CalibrationCredential(
        new CalibrationCredential.Identity(credentialId, "openai-compatible", "OpenAI"),
        new CalibrationCredential.Secrets(new byte[0], new byte[0], "sk-***"),
        new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()))));

    when(provider.capabilitiesFor(anyString(), anyString())).thenReturn(
        new CalibrationModelCapabilities(
            new CalibrationModelCapabilities.Inference(true, true, true, false),
            new CalibrationModelCapabilities.Features(false, false, true, true)));

    when(budget.reserve(any())).thenReturn(new BudgetReservation(
        UUID.randomUUID(), ModelFunction.EVALUATOR, LocalDate.now(), null,
        execution.run().identity().id(), execution.courseId(),
        BudgetReservation.Status.HELD, 2, 8_000, 0.0, Instant.now(), Instant.now().plusSeconds(300)));

    String profileHash = ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash.sha256(
        "Rubrica de prueba\ngpt-4o-mini");
    String responseJson = "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + profileHash
        + "\",\"scores\":[{\"unitId\":\"autonomy\",\"score\":85},"
        + "{\"unitId\":\"clarity\",\"score\":85},"
        + "{\"unitId\":\"progression\",\"score\":85},"
        + "{\"unitId\":\"compliance\",\"score\":85},"
        + "{\"unitId\":\"efficiency\",\"score\":85}]}";

    when(provider.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(responseJson, 10, 5, "fp"));
  }

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  @DisplayName("Corrida con curso sin IA falla con AI_DISABLED y 0 invocaciones al proveedor ni cuota")
  void corridaConCursoSinIaFallaConAiDisabled(CourseAiMode mode) {
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    var execution = buildExecution(runId, courseId, "COURSE");
    when(runs.loadExecution(runId)).thenReturn(execution);

    CourseAiGuard guard = new CourseAiGuard(id -> mode);
    RealCalibrationExecutor executor = createExecutor(guard, courseId);

    executor.execute(runId);

    // Criterio AC-13: falla por publisher.failAndPublish con failure_code=AI_DISABLED
    verify(publisher).failAndPublish(
        runId, courseId, RealCalibrationExecutor.FAILURE_AI_DISABLED, "Este curso no usa IA.");
    verify(runs).refreshStability(runId);

    // 0 invocaciones al proveedor, sin reserva de cuota ni consulta de credencial
    verifyNoInteractions(provider);
    verifyNoInteractions(budget);
    verifyNoInteractions(usage);
  }

  @Test
  @DisplayName("Corrida con curso con AI_ENABLED se ejecuta e invoca al proveedor")
  void corridaConCursoConAiEnabledEjecutaNormalmente() {
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    var execution = buildExecution(runId, courseId, "COURSE");
    when(runs.loadExecution(runId)).thenReturn(execution);
    setupActiveProviderAndCredential(execution);

    CourseAiGuard guard = new CourseAiGuard(
        id -> CourseAiMode.AI_ENABLED, id -> CalibrationPermission.ALLOWED);
    RealCalibrationExecutor executor = createExecutor(guard, courseId);

    executor.execute(runId);

    // No falla por AI_DISABLED
    verify(publisher, never()).failAndPublish(
        eq(runId), any(), eq(RealCalibrationExecutor.FAILURE_AI_DISABLED), any());

    // El proveedor fue invocado
    verify(provider).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }

  @Test
  @DisplayName("Corrida institucional (courseId == null, PLATFORM) ejecuta sin cambios aunque la guarda de curso tenga NO_AI")
  void corridaInstitucionalEjecutaSinCambios() {
    UUID runId = UUID.randomUUID();
    // PLATFORM tiene courseId nulo
    var execution = buildExecution(runId, null, "PLATFORM");
    when(runs.loadExecution(runId)).thenReturn(execution);
    setupActiveProviderAndCredential(execution);

    // Guarda que rechaza cualquier curso
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    RealCalibrationExecutor executor = createExecutor(guard, null);

    executor.execute(runId);

    // No falla por AI_DISABLED
    verify(publisher, never()).failAndPublish(
        eq(runId), any(), eq(RealCalibrationExecutor.FAILURE_AI_DISABLED), any());

    // El proveedor fue invocado para la corrida institucional
    verify(provider).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }

  @Test
  @DisplayName("Constructor de compatibilidad (guard null) no rompe corridas previas")
  void constructorLegacyFuncionaSinGuarda() {
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    var execution = buildExecution(runId, courseId, "COURSE");
    when(runs.loadExecution(runId)).thenReturn(execution);
    setupActiveProviderAndCredential(execution);

    var dependencies = new CalibrationExecutorDependencies(
        json, new CalibrationInferencePolicy(2048), skills, budget,
        configuredThresholds(courseId));
    // Usa constructor de 6 argumentos
    var executor = new RealCalibrationExecutor(
        runs, usage, provider, dependencies, publisher, promotion);

    executor.execute(runId);

    verify(publisher, never()).failAndPublish(
        eq(runId), any(), eq(RealCalibrationExecutor.FAILURE_AI_DISABLED), any());
    verify(provider).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }
}
