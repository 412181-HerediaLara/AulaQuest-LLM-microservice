package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import java.math.BigDecimal;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillCatalogRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAutoActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RealCalibrationExecutorTest {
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
  /** Outbox de resultados que comparten los ejecutores de cada test. */
  private final CalibrationResultEventPort events = mock(CalibrationResultEventPort.class);
  /** Promoción a EVALUATOR que comparten los ejecutores de cada test. */
  private final CalibratedEvaluatorPromotion promotion = mock(CalibratedEvaluatorPromotion.class);
  private static final UUID ORG = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");

  private CalibrationThresholds configuredThresholds() {
    return new CalibrationThresholds(
        new CalibrationVerdictProperties(BigDecimal.valueOf(5), 10, 10));
  }

  private Map<Dimension, Integer> uniformWeights() {
    var weights = new EnumMap<Dimension, Integer>(Dimension.class);
    for (var dimension : Dimension.values()) weights.put(dimension, 20);
    return Map.copyOf(weights);
  }

  private Map<Dimension, Integer> uniformScores(int value) {
    var scores = new EnumMap<Dimension, Integer>(Dimension.class);
    for (var dimension : Dimension.values()) scores.put(dimension, value);
    return Map.copyOf(scores);
  }

  private CalibrationRunRepository.Case aCase() {
    return new CalibrationRunRepository.Case(
        UUID.randomUUID(),
        json.createObjectNode().put("role", "STUDENT"),
        json.createObjectNode().put("topic", "colas"),
        uniformScores(85));
  }

  private static final String PROFILE_HASH =
      ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash.sha256("Rubrica de prueba\ngpt-4o-mini");

  private static String envelope(String profileHash, String... unitScores) {
    return "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + profileHash + "\",\"scores\":["
        + String.join(",", unitScores) + "]}";
  }

  private static String unit(String unitId, int score) {
    return "{\"unitId\":\"" + unitId + "\",\"score\":" + score + "}";
  }

  private String scoresJson(int value) {
    return envelope(PROFILE_HASH,
        unit("autonomy", value), unit("clarity", value), unit("progression", value),
        unit("compliance", value), unit("efficiency", value));
  }

  private CalibrationRunRepository.Execution execution(UUID runId, Long seed) {
    return execution(runId, seed, "COURSE");
  }

  private CalibrationRunRepository.Execution execution(UUID runId, Long seed, String stage) {
    // PLATFORM exige course_id NULL (V19); COURSE lleva el curso-cohorte.
    return execution(runId, seed, stage, "PLATFORM".equals(stage) ? null : UUID.randomUUID());
  }

  private CalibrationRunRepository.Execution execution(
      UUID runId, Long seed, String stage, UUID courseId) {
    return execution(runId, seed, stage, courseId, List.of(aCase(), aCase()));
  }

  /** Corrida con los casos dados, para los tests que necesitan más de dos casos. */
  private CalibrationRunRepository.Execution execution(
      UUID runId, Long seed, String stage, UUID courseId, List<CalibrationRunRepository.Case> cases) {
    var run =
        new CalibrationRunRepository.Run(
            new CalibrationRunRepository.RunIdentity(runId, courseId, stage),
            new CalibrationRunRepository.RunProgress("RUNNING", 0),
            new CalibrationRunRepository.RunTargets(null, null, null),
            new CalibrationRunRepository.RunMetrics(null, null),
            new CalibrationRunRepository.RunAudit(
                "MANUAL", Instant.now(), null, null, null, null));
    return new CalibrationRunRepository.Execution(
        run,
        new CalibrationRunRepository.Deployment(
            UUID.randomUUID(), UUID.randomUUID(), "openai-compatible", "gpt-4o-mini"),
        uniformWeights(),
        "Rubrica de prueba",
        cases,
        seed);
  }

  private CalibrationProviderPort provider() {
    var provider = mock(CalibrationProviderPort.class);
    when(provider.capabilitiesFor(anyString(), anyString()))
        .thenReturn(new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, false), new CalibrationModelCapabilities.Features(false, false, true, true)));
    return provider;
  }

  private ProviderCredentialPort.Credential activeCredential(UUID id) {
    return new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(id, "openai-compatible", "OpenAI"),
        new ProviderCredentialPort.CredentialSecrets(new byte[0], new byte[0], "sk-***"),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now()));
  }

  private RealCalibrationExecutor executorWithGuard(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      CourseAiGuard guard) {
    CalibrationRunExecutionPort port = runPort(runs);
    return new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), budgetFor(UUID.randomUUID()), configuredThresholds(), new CalibrationRepetitionProperties(1, 15, 5, 4096, 1)),
        new CalibrationResultPublisher(port, events, new CorrelationFactory()), promotion, guard);
  }

  private RealCalibrationExecutor executorWithBudget(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      GatewayBudgetPort budget) {
    return executor(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget);
  }

  private RealCalibrationExecutor executorWithoutSkillSetup(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway) {
    return executor(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class),
        budgetFor(UUID.randomUUID()));
  }

  /** Ejecutor con una sola llamada por caso: los tests que no tratan de repeticiones usan esta fábrica. */
  private RealCalibrationExecutor executor(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      CalibrationEvaluatorSkillsPort skills,
      GatewayBudgetPort budget) {
    return executorWithRepetitions(runs, usage, gateway, skills, budget, 1);
  }

  /** Ejecutor con {@code repetitions} llamadas por caso, para los tests de repeticiones.
   * @param repetitions repeticiones por caso (llm.calibration.repetitions) */
  private RealCalibrationExecutor executorWithRepetitions(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      CalibrationEvaluatorSkillsPort skills,
      GatewayBudgetPort budget,
      int repetitions) {
    CalibrationRunExecutionPort port = runPort(runs);
    return new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)), skills, budget,
            configuredThresholds(), new CalibrationRepetitionProperties(repetitions, 15, 5, 4096, 1)),
        new CalibrationResultPublisher(port, events, new CorrelationFactory()), promotion);
  }

  /** Ejecutor con la regla escalonada del perfil (2 llamadas, hasta 5), en serie.
   * @return ejecutor escalonado */
  private RealCalibrationExecutor executorStaged(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      GatewayBudgetPort budget) {
    CalibrationRunExecutionPort port = runPort(runs);
    var properties = new CalibrationRepetitionProperties(5, 15, 1, 4096, 1);
    var policy = new CalibrationInferencePolicy(properties,
        ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties.defaults(),
        new ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties(2, 5, 10, 20));
    return new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, policy, mock(CalibrationEvaluatorSkillsPort.class), budget,
            configuredThresholds(), properties),
        new CalibrationResultPublisher(port, events, new CorrelationFactory()), promotion);
  }

  private CalibrationCredentialPort credentialPort(ProviderCredentialRepository repository) {
    return new CalibrationCredentialPort() {
      @Override
      public Optional<CalibrationCredential> get(UUID credentialId) {
        return repository.get(credentialId).map(value -> new CalibrationCredential(
            new CalibrationCredential.Identity(value.id(), value.providerKey(), value.displayName()),
            new CalibrationCredential.Secrets(value.encryptedSecrets(), value.nonce(), value.mask()),
            new CalibrationCredential.Status(value.configuration(), value.state(), value.createdAt())));
      }

      @Override
      public void recordUsage(UUID deploymentId, String operation, int inputTokens, int outputTokens) {
        repository.recordUsage(deploymentId, operation, inputTokens, outputTokens);
      }

      @Override
      public void markVerifiedByCalibration(UUID deploymentId) {
        repository.markVerifiedByCalibration(deploymentId);
      }

      @Override
      public void activate(UUID deploymentId) { repository.activate(deploymentId); }

      @Override
      public void excludeFromCalibrationTarget(UUID deploymentId) {
        repository.excludeFromCalibrationTarget(deploymentId);
      }
    };
  }

  private CalibrationRunExecutionPort runPort(CalibrationRunRepository repository) {
    return new CalibrationRunExecutionPort() {
      @Override
      public CalibrationRunExecution loadExecution(UUID runId) {
        var source = repository.execution(runId);
        var run = source.run();
        var deployment = source.deployment();
        return new CalibrationRunExecution(
            new CalibrationRunExecution.RunContext(
                new CalibrationRunExecution.CalibrationRun(run.id(), run.courseId(), run.stage()),
                new CalibrationRunExecution.CalibrationDeployment(deployment.id(),
                    deployment.credentialId(), deployment.providerKey(), deployment.modelId())),
            new CalibrationRunExecution.Content(source.rubric(), source.rubricKind(),
                source.userPrompt(), source.dimensionKeys(), source.cases().stream()
                    .map(item -> new CalibrationRunExecution.CalibrationCase(item.id(), item.transcript(),
                        item.challengeContext(), item.humanScores(), item.dynamicHumanScores())).toList()),
            new CalibrationRunExecution.Scoring(source.weights(), source.dynamicWeights()),
            new CalibrationRunExecution.Inference(source.seed()));
      }

      @Override
      public Optional<CalibrationRunExecution.EffectiveProfile> loadEffectiveProfile(UUID runId) {
        return repository.effectiveProfile(runId).map(value ->
            new CalibrationRunExecution.EffectiveProfile(value.profileHash(), value.canonicalContent()));
      }

      @Override
      public void saveCase(UUID runId, CalibrationRunExecution.CalibrationCase item,
          Map<Dimension, Integer> scores, Map<Dimension, Integer> weights) {
        repository.saveCase(runId, new CalibrationRunRepository.Case(item.id(), item.transcript(),
            item.challengeContext(), item.humanScores(), item.dynamicHumanScores()), scores, weights);
      }

      @Override
      public void saveCaseModular(UUID runId, CalibrationRunExecution.CalibrationCase item,
          Map<String, Integer> scores, Map<String, java.math.BigDecimal> weights) {
        repository.saveCaseModular(runId, new CalibrationRunRepository.Case(item.id(), item.transcript(),
            item.challengeContext(), item.humanScores(), item.dynamicHumanScores()), scores, weights);
      }

      @Override
      public void progress(UUID runId, int value) { repository.progress(runId, value); }
      @Override
      public void recordInference(UUID runId, String policy, String fingerprint) {
        repository.recordInference(runId, policy, fingerprint);
      }
      @Override
      public boolean finish(UUID runId, boolean passed, java.math.BigDecimal mae, int max) {
        return repository.finish(runId, passed, mae, max);
      }
      @Override
      public boolean fail(UUID runId, String code, String detail) {
        return repository.fail(runId, code, detail);
      }
      @Override
      public void expire(UUID runId, String reason) { repository.expire(runId, reason); }
      @Override
      public void recordVerdict(UUID runId, String code, String detail) {
        repository.recordVerdict(runId, code, detail);
      }
    };
  }

  private GatewayBudgetPort budgetFor(UUID courseId) {
    var budget = mock(GatewayBudgetPort.class);
    when(budget.reserve(any())).thenReturn(heldReservation(UUID.randomUUID(), courseId));
    return budget;
  }

  private BudgetReservation heldReservation(UUID runId, UUID courseId) {
    return new BudgetReservation(
        UUID.randomUUID(), ModelFunction.EVALUATOR, LocalDate.now(), null, runId, courseId,
        BudgetReservation.Status.HELD, 2, 8_000, 0.0, Instant.now(), Instant.now().plusSeconds(300));
  }

  @ParameterizedTest
  @CsvSource({
      "DENIED,AI_DISABLED",
      "NOT_FOUND,COURSE_COHORT_NOT_FOUND",
      "UNAVAILABLE,CALIBRATION_DEPENDENCY_UNAVAILABLE"
  })
  void aDeniedPermissionFailsTheRunWithoutCallingTheProvider(
      CalibrationPermission permission, String expectedCode) {
    UUID runId = UUID.randomUUID();
    var runs = mock(CalibrationRunRepository.class);
    when(runs.execution(runId)).thenReturn(execution(runId, 0L));
    when(runs.fail(eq(runId), anyString(), anyString())).thenReturn(true);
    var usage = mock(ProviderCredentialRepository.class);
    var provider = provider();
    var guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED, id -> permission);
    var executor = executorWithGuard(runs, usage, provider, guard);

    executor.execute(runId);

    verify(provider, never()).invoke(any(), any(), any());
    verify(runs).fail(eq(runId), eq(expectedCode), anyString());
  }

  @Test
  void constructorRejectsMissingRequiredDependencies() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    CalibrationRunExecutionPort port = runPort(runs);
    var publisher = new CalibrationResultPublisher(port, mock(CalibrationResultEventPort.class),
        new CorrelationFactory());

    assertThatThrownBy(() -> new RealCalibrationExecutor(port, credentialPort(usage), null,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), mock(GatewayBudgetPort.class), configuredThresholds(), new CalibrationRepetitionProperties(1, 15, 5, 4096, 1)), publisher,
        promotion))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("provider es obligatorio");
    assertThatThrownBy(() -> new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), null, configuredThresholds(), new CalibrationRepetitionProperties(1, 15, 5, 4096, 1)), publisher, promotion))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("budget es obligatorio");
  }

  @Test
  void constructorRejectsAMissingPromotion() {
    CalibrationRunExecutionPort port = runPort(mock(CalibrationRunRepository.class));
    var publisher = new CalibrationResultPublisher(port, events, new CorrelationFactory());

    assertThatThrownBy(() -> new RealCalibrationExecutor(port,
        credentialPort(mock(ProviderCredentialRepository.class)), provider(),
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), mock(GatewayBudgetPort.class), configuredThresholds(), new CalibrationRepetitionProperties(1, 15, 5, 4096, 1)), publisher, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("promotion es obligatorio");
  }

  @Test
  void passedPlatformRunPromotesTheDeploymentToEvaluator() {
    var usage = mock(ProviderCredentialRepository.class);
    UUID runId = UUID.randomUUID();
    var execution = runPlatform(runId, usage, 85);

    verify(promotion).promote(execution.deployment().id(), runId);
    verify(usage, never()).excludeFromCalibrationTarget(any());
  }

  @Test
  void failedPlatformRunExcludesTheDeploymentWithoutPromotingIt() {
    var usage = mock(ProviderCredentialRepository.class);
    UUID runId = UUID.randomUUID();
    var execution = runPlatform(runId, usage, 5);

    verify(promotion, never()).promote(any(), any());
    verify(usage).excludeFromCalibrationTarget(execution.deployment().id());
  }

  // Un límite del proveedor no dice nada del modelo: dejar al destino vacío
  // dejaría a los cursos sin modelo con el que calibrar.
  @Test
  void aTechnicalFailureOfAPlatformRunKeepsTheDeploymentAsTarget() {
    var usage = mock(ProviderCredentialRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var gateway = provider();
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L, "PLATFORM", UUID.randomUUID());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException(
            "PROVIDER_HTTP_429", "redactado", null,
            ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.http(429)));

    executorWithBudget(runs, usage, gateway, budgetFor(execution.courseId())).execute(runId);

    verify(runs).fail(eq(runId), eq("PROVIDER_RATE_LIMIT"), anyString());
    verify(usage, never()).excludeFromCalibrationTarget(any());
  }

  @Test
  void aMalformedModelResponseOfAPlatformRunExcludesTheDeployment() {
    var usage = mock(ProviderCredentialRepository.class);
    var runs = mock(CalibrationRunRepository.class);
    var gateway = provider();
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L, "PLATFORM", UUID.randomUUID());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply("no es json", 0, 0, null));

    executorWithBudget(runs, usage, gateway, budgetFor(execution.courseId())).execute(runId);

    verify(runs).fail(eq(runId), eq("MALFORMED_MODEL_RESPONSE"), anyString());
    verify(usage).excludeFromCalibrationTarget(execution.deployment().id());
  }

  @Test
  void passedCourseRunDoesNotTouchTheEvaluatorAssignment() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 10, 5, "fp"));

    executorWithBudget(runs, usage, gateway, budgetFor(execution.courseId())).execute(runId);

    verify(promotion, never()).promote(any(), any());
  }

  private CalibrationRunRepository.Execution runPlatform(
      UUID runId, ProviderCredentialRepository usage, int score) {
    return runPlatform(runId, usage, score, null);
  }

  private CalibrationRunRepository.Execution runPlatform(
      UUID runId, ProviderCredentialRepository usage, int score, GatewayBudgetPort budgetParam) {
    var runs = mock(CalibrationRunRepository.class);
    var gateway = provider();
    // Corrida PLATFORM con cohorte sintético: en producción PLATFORM no usa la bolsa por curso,
    // pero estos tests ejercitan el orden entre la liquidación de la bolsa y la promoción; con
    // course_id nulo no se reservaría nada.
    var execution = execution(runId, 42L, "PLATFORM", UUID.randomUUID());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(score), 10, 5, "fp"));
    var budget = budgetParam != null ? budgetParam : budgetFor(execution.courseId());

    executorWithBudget(runs, usage, gateway, budget).execute(runId);
    return execution;
  }

  // Una promoción que falla después del PASSED no deja la reserva tomada: el
  // consumo ya se liquidó.
  @Test
  void aFailedPromotionStillConsumesTheQuotaOfThePassedRun() {
    var usage = mock(ProviderCredentialRepository.class);
    var budget = mock(GatewayBudgetPort.class);
    var reservation = heldReservation(UUID.randomUUID(), null);
    when(budget.reserve(any())).thenReturn(reservation);
    org.mockito.Mockito.doThrow(new IllegalArgumentException("El modelo no existe"))
        .when(promotion).promote(any(), any());

    runPlatform(UUID.randomUUID(), usage, 85, budget);

    verify(budget).consume(eq(reservation.reservationId()), any());
    verify(budget, never()).release(any());
  }

  // Al revés: si la liquidación falla, el modelo aprobado se promueve igual.
  @Test
  void aBillingFailureStillPromotesThePassedPlatformRun() {
    var usage = mock(ProviderCredentialRepository.class);
    var budget = mock(GatewayBudgetPort.class);
    when(budget.reserve(any())).thenReturn(heldReservation(UUID.randomUUID(), null));
    org.mockito.Mockito.doThrow(new IllegalStateException("billing unavailable"))
        .when(budget).consume(any(), any());
    UUID runId = UUID.randomUUID();

    var execution = runPlatform(runId, usage, 85, budget);

    verify(promotion).promote(execution.deployment().id(), runId);
    verify(budget, never()).release(any());
  }

  @Test
  void reservesBeforeProviderInvocationAndConsumesReportedUsageOnSuccess() {
    var validated = new java.util.concurrent.atomic.AtomicInteger();
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    var reservation = heldReservation(runId, execution.courseId());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          var attribution = ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.current();
          assertThat(attribution.courseCohortId()).isEqualTo(execution.run().courseId());
          assertThat(attribution.userId()).isNull();
          assertThat(attribution.domain()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.PLATFORM);
          return new CalibrationProviderReply(scoresJson(85), 100, 50, "fp", valid -> {
            assertThat(valid).isTrue();
            validated.incrementAndGet();
          });
        });
    when(budget.reserve(any())).thenReturn(reservation);

    executorWithBudget(runs, usage, gateway, budget).execute(runId);

    var order = inOrder(budget, gateway);
    order.verify(budget).reserve(any());
    order.verify(gateway, times(2)).invoke(any(UUID.class),
        any(CalibrationCredential.class), any(CalibrationProviderInvocation.class));
    verify(budget).consume(
        eq(reservation.reservationId()), eq(new GatewayBudgetPort.Usage(2, 300, 0.02)));
    assertThat(validated).hasValue(2);
  }

  @Test
  void consumesActualTokenUsageAfterSuccessfulCalibration() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    var reservation = heldReservation(runId, execution.courseId());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 10, 5, "fp"));
    when(budget.reserve(any())).thenReturn(reservation);

    executorWithBudget(runs, usage, gateway, budget).execute(runId);

    var order = inOrder(gateway, budget);
    order.verify(gateway, times(2)).invoke(any(UUID.class),
        any(CalibrationCredential.class), any(CalibrationProviderInvocation.class));
    order.verify(budget)
        .consume(
            eq(reservation.reservationId()), eq(new GatewayBudgetPort.Usage(2, 30, 0.02)));
  }

  @Test
  void billingFailureAfterFinishedRunDoesNotReleaseQuotaOrOverwriteRunAsFailed() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    var reservation = heldReservation(runId, execution.courseId());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 10, 5, "fp"));
    when(budget.reserve(any())).thenReturn(reservation);
    org.mockito.Mockito.doThrow(new IllegalStateException("billing unavailable"))
        .when(budget).consume(any(), any());

    executorWithBudget(runs, usage, gateway, budget).execute(runId);

    verify(runs).finish(eq(runId), eq(true), any(), anyInt());
    verify(budget).consume(eq(reservation.reservationId()), any());
    verify(budget, never()).release(any());
    verify(runs, never()).fail(any(), anyString(), anyString());
  }

  @Test
  void quotaRejectionFailsRunWithoutCallingProvider() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(budget.reserve(any()))
        .thenThrow(new BudgetExceededException(ModelFunction.EVALUATOR, "exceeded"));

    executorWithBudget(runs, usage, gateway, budget).execute(runId);

    verify(gateway, never()).invoke(any(UUID.class),
        any(CalibrationCredential.class), any(CalibrationProviderInvocation.class));
    verify(runs).fail(eq(runId), eq("QUOTA_EXCEEDED"), anyString());
  }

  @Test
  void releasesReservationWhenExecutionFailsAfterReserve() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    var reservation = heldReservation(runId, execution.courseId());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(budget.reserve(any())).thenReturn(reservation);
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenThrow(new IllegalStateException("provider failure"));

    executorWithBudget(runs, usage, gateway, budget).execute(runId);

    var order = inOrder(budget, runs);
    order.verify(budget).release(reservation.reservationId());
    order.verify(runs).fail(eq(runId), eq("CALIBRATION_EXECUTION_FAILED"), anyString());
  }

  @Test
  void consumesMeasuredUsageWhenALaterCalibrationCaseFails() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    var reservation = heldReservation(runId, execution.courseId());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(budget.reserve(any())).thenReturn(reservation);
    when(gateway.invoke(any(), any(), any()))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 10, 5, "fp"))
        .thenThrow(new IllegalStateException("provider failure on second case"));

    executorWithBudget(runs, usage, gateway, budget).execute(runId);

    var order = inOrder(budget, runs);
    order.verify(budget).consume(reservation.reservationId(), new GatewayBudgetPort.Usage(1, 15, 0.01));
    order.verify(runs).fail(eq(runId), eq("CALIBRATION_EXECUTION_FAILED"), anyString());
    verify(budget, never()).release(any());
  }

  @Test
  void firstMalformedResponseStillConsumesItsObservedTokens() {
    var fixture = quotaFixture();
    var classified = new java.util.concurrent.atomic.AtomicReference<Boolean>();
    when(fixture.gateway().invoke(any(), any(), any()))
        .thenReturn(new CalibrationProviderReply("{invalid", 23, 7, "fixture-fp", classified::set));

    fixture.executor().execute(fixture.runId());

    assertThat(classified).hasValue(false);
    // El caso 1 falla, pero el caso 2 también se evalúa y su respuesta también se cobra: 2 llamadas, 60 tokens.
    verify(fixture.budget()).consume(fixture.reservation().reservationId(),
        new GatewayBudgetPort.Usage(2, 60, 0.02));
    verify(fixture.budget(), never()).release(any());
    verify(fixture.runs()).fail(eq(fixture.runId()), eq("MALFORMED_MODEL_RESPONSE"),
        org.mockito.ArgumentMatchers.contains("caso 1 de 2"));
    verify(fixture.runs(), never()).saveCase(any(), any(CalibrationRunRepository.Case.class), any(), any());
    verify(fixture.runs(), never()).finish(any(), org.mockito.ArgumentMatchers.anyBoolean(), any(), anyInt());
  }

  @Test
  void malformedSecondResponseSettlesBothRepliesWithoutPublishingSuccess() {
    var fixture = quotaFixture();
    when(fixture.gateway().invoke(any(), any(), any()))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 20, 5, "fixture-fp"))
        .thenReturn(new CalibrationProviderReply("{invalid", 31, 4, "fixture-fp"));

    fixture.executor().execute(fixture.runId());

    var order = inOrder(fixture.budget(), fixture.runs());
    order.verify(fixture.budget()).consume(fixture.reservation().reservationId(),
        new GatewayBudgetPort.Usage(2, 60, 0.02));
    order.verify(fixture.runs()).fail(eq(fixture.runId()), eq("MALFORMED_MODEL_RESPONSE"),
        org.mockito.ArgumentMatchers.contains("caso 2 de 2"));
    verify(fixture.runs(), times(1)).saveCase(eq(fixture.runId()),
        any(CalibrationRunRepository.Case.class), any(), any());
    verify(fixture.budget(), never()).release(any());
    verify(fixture.runs(), never()).finish(any(), org.mockito.ArgumentMatchers.anyBoolean(), any(), anyInt());
  }

  @Test
  void zeroTokensStillCountAReplyBeforeTheNextTransportFailure() {
    var fixture = quotaFixture();
    when(fixture.gateway().invoke(any(), any(), any()))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 0, 0, null))
        .thenThrow(new IllegalStateException("synthetic transport failure"));

    fixture.executor().execute(fixture.runId());

    verify(fixture.budget()).consume(fixture.reservation().reservationId(),
        new GatewayBudgetPort.Usage(1, 0, 0.01));
    verify(fixture.budget(), never()).release(any());
    verify(fixture.runs()).fail(eq(fixture.runId()), eq("CALIBRATION_EXECUTION_FAILED"), anyString());
  }

  @Test
  void settlementFailureDoesNotReplaceTheOriginalCalibrationDiagnosis() {
    var fixture = quotaFixture();
    when(fixture.gateway().invoke(any(), any(), any()))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 20, 5, null))
        .thenReturn(new CalibrationProviderReply("{invalid", 31, 4, null));
    org.mockito.Mockito.doThrow(new IllegalStateException("synthetic quota storage failure"))
        .when(fixture.budget()).consume(any(), any());

    fixture.executor().execute(fixture.runId());

    verify(fixture.budget()).consume(fixture.reservation().reservationId(),
        new GatewayBudgetPort.Usage(2, 60, 0.02));
    verify(fixture.runs()).fail(eq(fixture.runId()), eq("MALFORMED_MODEL_RESPONSE"),
        org.mockito.ArgumentMatchers.contains("caso 2 de 2"));
    verify(fixture.budget(), never()).release(any());
  }

  @Test
  void aReleaseFailureStillRecordsTheRunFailureWhenNoReplyWasObserved() {
    var fixture = quotaFixture();
    when(fixture.gateway().invoke(any(), any(), any()))
        .thenThrow(new IllegalStateException("synthetic provider failure before reply"));
    org.mockito.Mockito.doThrow(new IllegalStateException("synthetic quota storage failure"))
        .when(fixture.budget()).release(fixture.reservation().reservationId());

    fixture.executor().execute(fixture.runId());

    verify(fixture.budget()).release(fixture.reservation().reservationId());
    verify(fixture.budget(), never()).consume(any(), any());
    verify(fixture.runs()).fail(eq(fixture.runId()), eq("CALIBRATION_EXECUTION_FAILED"), anyString());
  }

  private QuotaFixture quotaFixture() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    var reservation = heldReservation(runId, execution.courseId());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(budget.reserve(any())).thenReturn(reservation);
    return new QuotaFixture(runId, runs, gateway, budget, reservation,
        executorWithBudget(runs, usage, gateway, budget));
  }

  private record QuotaFixture(
      UUID runId,
      CalibrationRunRepository runs,
      CalibrationProviderPort gateway,
      GatewayBudgetPort budget,
      BudgetReservation reservation,
      RealCalibrationExecutor executor) { }

  @Test
  void executesCasesAndRecordsMetricsAndArtifacts() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 100, 50, "fp-xyz"));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs, times(2)).saveCase(eq(runId),
        any(CalibrationRunRepository.Case.class), any(), any());
    verify(usage, times(2)).recordUsage(execution.deployment().id(), "EVALUATION", 100, 50);
    verify(runs, times(2)).progress(eq(runId), any(Integer.class));
    verify(runs).recordInference(eq(runId), anyString(), eq("fp-xyz"));
    verify(runs).finish(eq(runId), eq(true), any(), anyInt());
    verify(runs, never()).recordVerdict(any(), any(), any());
  }

  /** Deja lista una corrida de curso: ejecución, credencial activa y reserva de cuota.
   * @return la ejecución preparada */
  private CalibrationRunRepository.Execution prepareRun(
      CalibrationRunRepository runs, ProviderCredentialRepository usage, GatewayBudgetPort budget, UUID runId) {
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(budget.reserve(any())).thenReturn(heldReservation(runId, execution.courseId()));
    return execution;
  }

  /** Responde las respuestas dadas en orden, una por llamada; cuando se acaban repite la última.
   * @param gateway proveedor falso
   * @param replies texto de cada respuesta, en el orden de las llamadas */
  private void scriptReplies(CalibrationProviderPort gateway, String... replies) {
    var calls = new java.util.concurrent.atomic.AtomicInteger();
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          int index = Math.min(calls.getAndIncrement(), replies.length - 1);
          return new CalibrationProviderReply(replies[index], 10, 5, "fp");
        });
  }

  /** Respuesta estándar con AUTONOMY en {@code autonomy} y las demás dimensiones en {@code others}. */
  private String scoresJsonWith(int autonomy, int others) {
    return envelope(PROFILE_HASH,
        unit("autonomy", autonomy), unit("clarity", others), unit("progression", others),
        unit("compliance", others), unit("efficiency", others));
  }

  @Test
  void aCaseSavesAndJudgesTheMedianOfItsThreeRepetitions() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    // Caso 1: AUTONOMY 60, 80 y 70. Caso 2: todo en 85.
    scriptReplies(gateway, scoresJsonWith(60, 85), scoresJsonWith(80, 85), scoresJsonWith(70, 85),
        scoresJsonWith(85, 85), scoresJsonWith(85, 85), scoresJsonWith(85, 85));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 3)
        .execute(runId);

    var saved = org.mockito.ArgumentCaptor.forClass(Map.class);
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), saved.capture(), any());
    assertThat(saved.getAllValues().get(0)).containsEntry(Dimension.AUTONOMY, 70);
    assertThat(saved.getAllValues().get(0)).containsEntry(Dimension.CLARITY, 85);
    // AUTONOMY 70 contra 85 humano supera el máximo por dimensión (10): el juicio usa la mediana.
    verify(runs).finish(eq(runId), eq(false), any(), anyInt());
    verify(gateway, times(6)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }

  @Test
  void stagedRuleStopsAtTwoCallsWhenTheyAgree() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    scriptReplies(gateway, scoresJsonWith(80, 85), scoresJsonWith(84, 85),
        scoresJsonWith(85, 85), scoresJsonWith(85, 85));

    executorStaged(runs, usage, gateway, budget).execute(runId);

    var saved = org.mockito.ArgumentCaptor.forClass(Map.class);
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), saved.capture(), any());
    assertThat(saved.getAllValues().get(0)).containsEntry(Dimension.AUTONOMY, 82);
    verify(gateway, times(4)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }

  @Test
  void stagedRuleCompletesFiveCallsAndUsesTheMedianWhenTheyDisagree() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    // Caso 1: 60 y 85 difieren más de 20 en AUTONOMY: escala a 5 (60, 85, 70, 72, 68) y la mediana es 70.
    scriptReplies(gateway, scoresJsonWith(60, 85), scoresJsonWith(85, 85), scoresJsonWith(70, 85),
        scoresJsonWith(72, 85), scoresJsonWith(68, 85), scoresJsonWith(85, 85), scoresJsonWith(85, 85));

    executorStaged(runs, usage, gateway, budget).execute(runId);

    var saved = org.mockito.ArgumentCaptor.forClass(Map.class);
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), saved.capture(), any());
    assertThat(saved.getAllValues().get(0)).containsEntry(Dimension.AUTONOMY, 70);
    verify(gateway, times(7)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }

  @Test
  void stagedRuleFailsTheCaseWhenFewerThanTwoRepetitionsAreValid() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    scriptReplies(gateway, scoresJsonWith(60, 85), "no es json");

    executorStaged(runs, usage, gateway, budget).execute(runId);

    verify(runs).fail(eq(runId), eq("MALFORMED_MODEL_RESPONSE"),
        org.mockito.ArgumentMatchers.contains("caso 1 de 2"));
    verify(runs, never()).saveCase(any(), any(CalibrationRunRepository.Case.class), any(), any());
  }

  @Test
  void aMalformedRepetitionIsDiscardedAndTheMedianUsesTheValidOnes() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    // Caso 1: AUTONOMY 60, respuesta malformada y 80. La mediana de las dos válidas es 70.
    scriptReplies(gateway, scoresJsonWith(60, 85), "no es json", scoresJsonWith(80, 85),
        scoresJsonWith(85, 85), scoresJsonWith(85, 85), scoresJsonWith(85, 85));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 3)
        .execute(runId);

    var saved = org.mockito.ArgumentCaptor.forClass(Map.class);
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), saved.capture(), any());
    assertThat(saved.getAllValues().get(0)).containsEntry(Dimension.AUTONOMY, 70);
    // Las seis llamadas se registran en el consumo, también la malformada: se cobró igual.
    verify(usage, times(6)).recordUsage(any(UUID.class), eq("EVALUATION"), eq(10), eq(5));
    verify(runs, never()).fail(any(), any(), any());
  }

  @Test
  void aCaseWhoseRepetitionsAreAllMalformedFailsTheRunAsBefore() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    scriptReplies(gateway, "no es json");

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 3)
        .execute(runId);

    // El caso 1 agota sus 3 repeticiones y el caso 2 también se evalúa: un caso fallido no corta la corrida.
    verify(gateway, times(6)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs).fail(eq(runId), eq("MALFORMED_MODEL_RESPONSE"),
        org.mockito.ArgumentMatchers.contains("caso 1 de 2"));
    verify(runs, never()).saveCase(any(), any(CalibrationRunRepository.Case.class), any(), any());
  }

  /** Responde en orden: un texto es una respuesta del proveedor y una excepción se lanza tal cual.
   * Cuando se acaban, repite la última.
   * @param gateway proveedor falso
   * @param outcomes texto (respuesta) o {@link RuntimeException} (falla), en orden de llamadas */
  private void scriptOutcomes(CalibrationProviderPort gateway, Object... outcomes) {
    var calls = new java.util.concurrent.atomic.AtomicInteger();
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          Object outcome = outcomes[Math.min(calls.getAndIncrement(), outcomes.length - 1)];
          if (outcome instanceof RuntimeException failure) {
            throw failure;
          }
          return new CalibrationProviderReply((String) outcome, 10, 5, "fp");
        });
  }

  /** Falla del proveedor con un status HTTP, como la que deja pasar el adaptador tras sus reintentos.
   * @param status status HTTP de la falla
   * @return excepción del proveedor */
  private static ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException providerFailure(int status) {
    return new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException(
        "PROVIDER_HTTP_" + status, "redactado", null,
        ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.http(status));
  }

  /** Corrida de prueba con tres casos, para ver qué pasa con los casos siguientes a una falla.
   * @return corrida preparada y lista para ejecutar */
  private CalibrationRunRepository.Execution prepareRunWithThreeCases(
      CalibrationRunRepository runs, ProviderCredentialRepository usage, GatewayBudgetPort budget, UUID runId) {
    var execution = execution(runId, 42L, "COURSE", UUID.randomUUID(),
        List.of(aCase(), aCase(), aCase()));
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(budget.reserve(any())).thenReturn(heldReservation(runId, execution.courseId()));
    return execution;
  }

  /** Ejecutor con tiempos y reloj explícitos.
   * @param repetitions repeticiones por caso
   * @param timing timeout por llamada y tope de la corrida
   * @param clock reloj que mide el tope */
  private RealCalibrationExecutor executorWithTiming(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      GatewayBudgetPort budget,
      int repetitions,
      ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties timing,
      Clock clock) {
    CalibrationRunExecutionPort port = runPort(runs);
    return new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), budget, configuredThresholds(),
            new CalibrationRepetitionProperties(repetitions, 15, 5, 4096, 1), timing, clock),
        new CalibrationResultPublisher(port, events, new CorrelationFactory()), promotion);
  }

  /** Reloj de prueba que solo avanza cuando el test lo pide. */
  private static final class MutableClock extends Clock {
    /** Instante actual del reloj. */
    private volatile Instant now = Instant.parse("2026-11-16T12:00:00Z");

    /** @param by cuánto avanza el reloj */
    void advance(Duration by) {
      now = now.plus(by);
    }

    @Override
    public java.time.ZoneId getZone() {
      return java.time.ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  @Test
  void aProviderFailedRepetitionIsDiscardedAndTheMedianUsesTheOtherTwo() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    // Caso 1: AUTONOMY 60, falla del proveedor y 80. La mediana de las dos válidas es 70.
    scriptOutcomes(gateway, scoresJsonWith(60, 85), providerFailure(429), scoresJsonWith(80, 85),
        scoresJsonWith(85, 85), scoresJsonWith(85, 85), scoresJsonWith(85, 85));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 3)
        .execute(runId);

    var saved = org.mockito.ArgumentCaptor.forClass(Map.class);
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), saved.capture(), any());
    assertThat(saved.getAllValues().get(0)).containsEntry(Dimension.AUTONOMY, 70);
    // La corrida termina con juicio normal: la falla de una repetición no la invalida.
    verify(runs).finish(eq(runId), eq(false), any(), anyInt());
    verify(runs, never()).fail(any(), any(), any());
    verify(gateway, times(6)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }

  @Test
  void aCaseWhoseRepetitionsAllFailAtTheProviderDoesNotStopTheNextCases() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRunWithThreeCases(runs, usage, budget, runId);
    String ok = scoresJsonWith(85, 85);
    // Caso 1 bien; caso 2 con 3 fallas del proveedor; caso 3 bien.
    scriptOutcomes(gateway, ok, ok, ok, providerFailure(429), providerFailure(429), providerFailure(429),
        ok, ok, ok);

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 3)
        .execute(runId);

    // Los tres casos se invocaron: 3 + 3 + 3 llamadas.
    verify(gateway, times(9)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    // Los casos 1 y 3 se guardan; el 2 no.
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
    // Sin veredicto: ni resultado publicado, ni finish, ni recordVerdict.
    verify(runs, never()).finish(any(), anyBoolean(), any(), anyInt());
    verify(runs, never()).recordVerdict(any(), any(), any());
    verify(events, never()).publish(any(), any());
    // La corrida falla con el mismo código que hoy da esa falla del proveedor.
    verify(runs).fail(eq(runId), eq("PROVIDER_RATE_LIMIT"), anyString());
  }

  @Test
  void aCaseWhoseRepetitionsAreAllMalformedDoesNotStopTheNextCases() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRunWithThreeCases(runs, usage, budget, runId);
    String ok = scoresJsonWith(85, 85);
    // Caso 1 bien; caso 2 con 3 respuestas mal formadas; caso 3 bien.
    scriptOutcomes(gateway, ok, ok, ok, "no es json", "no es json", "no es json", ok, ok, ok);

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 3)
        .execute(runId);

    verify(gateway, times(9)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
    verify(runs, never()).finish(any(), anyBoolean(), any(), anyInt());
    verify(runs, never()).recordVerdict(any(), any(), any());
    verify(events, never()).publish(any(), any());
    // Falla con el código de respuesta mal formada de hoy, citando el primer caso fallido.
    verify(runs).fail(eq(runId), eq("MALFORMED_MODEL_RESPONSE"),
        org.mockito.ArgumentMatchers.contains("caso 2 de 3"));
  }

  @Test
  void aSpentTimeBudgetStopsInvokingTheProviderAndFailsTheRun() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRunWithThreeCases(runs, usage, budget, runId);
    var clock = new MutableClock();
    var timing = new ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties(30_000, 60_000L);
    String ok = scoresJsonWith(85, 85);
    // La primera llamada consume más que el tope de la corrida (60 s) con el reloj falso.
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          clock.advance(Duration.ofSeconds(61));
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });

    executorWithTiming(runs, usage, gateway, budget, 1, timing, clock).execute(runId);

    // Después del caso 1 no se invoca más: el caso 2 y el 3 quedan fallidos sin llamar al proveedor.
    verify(gateway, times(1)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs, times(1)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
    verify(runs, never()).finish(any(), anyBoolean(), any(), anyInt());
    verify(events, never()).publish(any(), any());
    // El tope de tiempo de la corrida tiene su propio código de falla.
    verify(runs).fail(eq(runId), eq("CALIBRATION_TIME_BUDGET_EXCEEDED"), anyString());
  }

  @Test
  void theConfiguredCallTimeoutReachesEachProviderInvocation() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    scriptOutcomes(gateway, scoresJsonWith(85, 85));
    var timing = new ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties(45_000, 600_000L);

    executorWithTiming(runs, usage, gateway, budget, 1, timing, new MutableClock()).execute(runId);

    var invocations = org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway, times(2)).invoke(any(UUID.class), any(CalibrationCredential.class), invocations.capture());
    assertThat(invocations.getAllValues())
        .allSatisfy(invocation -> assertThat(invocation.timeout()).isEqualTo(Duration.ofSeconds(45)));
  }

  /** Ejecutor con 3 repeticiones por caso y {@code parallel} simultáneas.
   * @param parallel repeticiones que corren a la vez (llm.calibration.parallel-repetitions)
   * @param timing timeout por llamada y tope de la corrida
   * @param clock reloj que mide el tope */
  private RealCalibrationExecutor executorParallel(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      GatewayBudgetPort budget,
      int parallel,
      ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties timing,
      Clock clock) {
    CalibrationRunExecutionPort port = runPort(runs);
    return new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), budget, configuredThresholds(),
            new CalibrationRepetitionProperties(3, 15, parallel, 4096, 1), timing, clock),
        new CalibrationResultPublisher(port, events, new CorrelationFactory()), promotion);
  }

  private RealCalibrationExecutor executorParallel(
      CalibrationRunRepository runs, ProviderCredentialRepository usage, CalibrationProviderPort gateway,
      GatewayBudgetPort budget, int parallel) {
    return executorParallel(runs, usage, gateway, budget, parallel,
        ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties.defaults(),
        Clock.systemUTC());
  }

  /** Proveedor que tarda {@code delayMs} por llamada y cuenta cuántas corren a la vez.
   * @param maxConcurrent máximo de llamadas simultáneas observado */
  private void slowProvider(CalibrationProviderPort gateway, long delayMs,
      java.util.concurrent.atomic.AtomicInteger maxConcurrent) {
    var running = new java.util.concurrent.atomic.AtomicInteger();
    String ok = scoresJsonWith(85, 85);
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          maxConcurrent.accumulateAndGet(running.incrementAndGet(), Math::max);
          try {
            Thread.sleep(delayMs);
          } finally {
            running.decrementAndGet();
          }
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });
  }

  /** Proveedor que responde bien y retiene cada llamada hasta que la sonda junte las esperadas en vuelo.
   * @param probe sonda que mide las llamadas simultáneas sin depender del reloj */
  private void gatedProvider(CalibrationProviderPort gateway, StagedRepetitionRunnerTest.InFlightProbe probe) {
    String ok = scoresJsonWith(85, 85);
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          probe.pass();
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });
  }

  @Test
  void parallelRepetitionsOfACaseTakeAboutOneCallInsteadOfThree() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    var probe = new StagedRepetitionRunnerTest.InFlightProbe(3);
    gatedProvider(gateway, probe);

    executorParallel(runs, usage, gateway, budget, 3).execute(runId);

    // Las 3 repeticiones del caso corren juntas (en serie la sonda no se abre y el máximo queda en 1)
    // y los casos van de a uno: nunca hay más de 3 llamadas a la vez.
    assertThat(probe.peak()).isEqualTo(3);
    verify(gateway, times(6)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
  }

  @Test
  void withOneParallelRepetitionTheCallsRunOneAfterAnother() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    var maxConcurrent = new java.util.concurrent.atomic.AtomicInteger();
    slowProvider(gateway, 20, maxConcurrent);

    executorParallel(runs, usage, gateway, budget, 1).execute(runId);

    assertThat(maxConcurrent).hasValue(1);
    var sent = org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway, times(6)).invoke(any(UUID.class), any(CalibrationCredential.class), sent.capture());
    assertThat(sent.getAllValues().subList(0, 3)).extracting(invocation -> invocation.settings().seed())
        .containsExactly(42L, 43L, 44L);
  }

  @Test
  void theParallelLimitCapsTheSimultaneousCallsOfACase() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    var probe = new StagedRepetitionRunnerTest.InFlightProbe(2);
    gatedProvider(gateway, probe);

    executorParallel(runs, usage, gateway, budget, 2).execute(runId);

    assertThat(probe.peak()).isEqualTo(2);
    verify(gateway, times(6)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }

  @Test
  void parallelCallsKeepTheUsageAndTheQuotaSettlementExact() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    slowProvider(gateway, 30, new java.util.concurrent.atomic.AtomicInteger());

    executorParallel(runs, usage, gateway, budget, 3).execute(runId);

    // 6 respuestas de 10 + 5 tokens: ni una de más ni una de menos aunque lleguen a la vez.
    verify(usage, times(6)).recordUsage(any(UUID.class), eq("EVALUATION"), eq(10), eq(5));
    verify(budget).consume(any(), eq(new GatewayBudgetPort.Usage(6, 90L, CalibrationQuotaReservation.costOf(6))));
  }

  @Test
  void aFailingRepetitionDoesNotStopTheOthersOfItsCase() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    String ok = scoresJsonWith(85, 85);
    // La repetición de semilla 43 (la segunda de cada caso) falla en el proveedor.
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          var sent = invocation.getArgument(2, CalibrationProviderInvocation.class);
          if (sent.settings().seed() == 43L) {
            throw providerFailure(503);
          }
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });

    executorParallel(runs, usage, gateway, budget, 3).execute(runId);

    verify(gateway, times(6)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(usage, times(4)).recordUsage(any(UUID.class), eq("EVALUATION"), eq(10), eq(5));
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
    verify(runs, never()).fail(any(), any(), any());
  }

  @Test
  void eachParallelCallSeesTheCallersAttributionTraceAndOrganization() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var execution = prepareRun(runs, usage, budget, runId);
    UUID organization = UUID.randomUUID();
    var seen = new java.util.concurrent.ConcurrentLinkedQueue<String>();
    var onVirtualThreads = new java.util.concurrent.atomic.AtomicInteger();
    String ok = scoresJsonWith(85, 85);
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          var attribution = ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.current();
          seen.add(org.slf4j.MDC.get("traceparent") + "|" + org.slf4j.MDC.get("requestId") + "|"
              + new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext().organizationId().orElse(null)
              + "|" + attribution.courseCohortId() + "|" + attribution.domain());
          if (Thread.currentThread().isVirtual()) {
            onVirtualThreads.incrementAndGet();
          }
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });
    var executor = executorParallel(runs, usage, gateway, budget, 3);
    org.slf4j.MDC.put("traceparent", "00-trace-01");
    org.slf4j.MDC.put("requestId", "req-1");

    try (var ignored = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()
        .bindOrganization(organization)) {
      executor.execute(runId);
    } finally {
      org.slf4j.MDC.clear();
    }

    String expected = "00-trace-01|req-1|" + organization + "|" + execution.courseId() + "|"
        + ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.PLATFORM;
    assertThat(seen).hasSize(6).containsOnly(expected);
    assertThat(onVirtualThreads).hasValue(6);
  }

  @Test
  void interruptingTheRunCutsTheRepetitionsInFlight() throws InterruptedException {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    var started = new java.util.concurrent.CountDownLatch(3);
    var interrupted = new java.util.concurrent.CountDownLatch(3);
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          started.countDown();
          try {
            Thread.sleep(60_000);
          } catch (InterruptedException cut) {
            interrupted.countDown();
          }
          throw providerFailure(503);
        });
    var executor = executorParallel(runs, usage, gateway, budget, 3);
    var runner = new Thread(() -> executor.execute(runId));
    runner.start();

    assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    runner.interrupt();
    runner.join(5_000);

    assertThat(runner.isAlive()).isFalse();
    assertThat(interrupted.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
    verify(runs).fail(eq(runId), anyString(), anyString());
    verify(gateway, times(3)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
  }

  @Test
  void aSpentTimeBudgetStopsTheParallelRepetitionsOfTheNextCase() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    var clock = new MutableClock();
    var timing = new ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties(30_000, 60_000L);
    var allStarted = new java.util.concurrent.CountDownLatch(3);
    String ok = scoresJsonWith(85, 85);
    // Las tres repeticiones del caso 1 arrancan juntas (si fueran en serie, el latch nunca se abriría)
    // y juntas superan el tope de la corrida con el reloj falso.
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          allStarted.countDown();
          assertThat(allStarted.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
          clock.advance(Duration.ofSeconds(61));
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });

    executorParallel(runs, usage, gateway, budget, 3, timing, clock).execute(runId);

    verify(gateway, times(3)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs, times(1)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
    verify(runs, never()).finish(any(), anyBoolean(), any(), anyInt());
    verify(runs).fail(eq(runId), eq("CALIBRATION_TIME_BUDGET_EXCEEDED"), anyString());
  }

  /** Ejecutor con una repetición por caso, {@code parallelCases} casos a la vez y el reloj dado.
   * @param parallelCases casos simultáneos (llm.calibration.parallel-cases)
   * @param timing timeout por llamada y tope de la corrida
   * @param clock reloj que mide el tope */
  private RealCalibrationExecutor executorCases(
      CalibrationRunRepository runs, ProviderCredentialRepository usage, CalibrationProviderPort gateway,
      GatewayBudgetPort budget, int parallelCases,
      ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties timing, Clock clock) {
    CalibrationRunExecutionPort port = runPort(runs);
    return new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), budget, configuredThresholds(),
            new CalibrationRepetitionProperties(1, 15, 1, 4096, parallelCases), timing, clock),
        new CalibrationResultPublisher(port, events, new CorrelationFactory()), promotion);
  }

  private RealCalibrationExecutor executorCases(
      CalibrationRunRepository runs, ProviderCredentialRepository usage, CalibrationProviderPort gateway,
      GatewayBudgetPort budget, int parallelCases) {
    return executorCases(runs, usage, gateway, budget, parallelCases,
        ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties.defaults(),
        Clock.systemUTC());
  }

  /** Caso reconocible en el prompt por su tema. */
  private CalibrationRunRepository.Case caseOn(String topic) {
    return new CalibrationRunRepository.Case(UUID.randomUUID(), json.createObjectNode().put("role", "STUDENT"),
        json.createObjectNode().put("topic", topic), uniformScores(85));
  }

  private List<CalibrationRunRepository.Case> casesOn(String... topics) {
    return java.util.Arrays.stream(topics).map(this::caseOn).toList();
  }

  private CalibrationRunRepository.Execution prepareCases(CalibrationRunRepository runs,
      ProviderCredentialRepository usage, GatewayBudgetPort budget, UUID runId,
      List<CalibrationRunRepository.Case> cases) {
    var execution = execution(runId, 42L, "COURSE", UUID.randomUUID(), cases);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(budget.reserve(any())).thenReturn(heldReservation(runId, execution.courseId()));
    return execution;
  }

  /** Proveedor que responde bien tras {@code delayOf(prompt)} ms y mide las llamadas simultáneas. */
  private void delayedByCase(CalibrationProviderPort gateway,
      java.util.function.ToLongFunction<String> delayOf, java.util.concurrent.atomic.AtomicInteger maxConcurrent) {
    var running = new java.util.concurrent.atomic.AtomicInteger();
    String ok = scoresJsonWith(85, 85);
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          maxConcurrent.accumulateAndGet(running.incrementAndGet(), Math::max);
          try {
            Thread.sleep(delayOf.applyAsLong(invocation.getArgument(2, CalibrationProviderInvocation.class).prompt()));
          } finally {
            running.decrementAndGet();
          }
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });
  }

  @Test
  void parallelCasesTakeAboutOneCaseInsteadOfFive() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareCases(runs, usage, budget, runId, casesOn("a1", "a2", "a3", "a4", "a5"));
    var probe = new StagedRepetitionRunnerTest.InFlightProbe(5);
    gatedProvider(gateway, probe);

    executorCases(runs, usage, gateway, budget, 5).execute(runId);

    // Los 5 casos corren juntos: en serie la sonda no se abre y el máximo queda en 1.
    assertThat(probe.peak()).isEqualTo(5);
    verify(gateway, times(5)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs, times(5)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
    verify(runs, never()).fail(any(), any(), any());
  }

  @Test
  void withOneParallelCaseTheCasesRunOneAfterAnotherInOrder() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareCases(runs, usage, budget, runId, casesOn("b1", "b2", "b3", "b4"));
    var maxConcurrent = new java.util.concurrent.atomic.AtomicInteger();
    delayedByCase(gateway, prompt -> 20, maxConcurrent);

    executorCases(runs, usage, gateway, budget, 1).execute(runId);

    assertThat(maxConcurrent).hasValue(1);
    var sent = org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway, times(4)).invoke(any(UUID.class), any(CalibrationCredential.class), sent.capture());
    assertThat(sent.getAllValues()).extracting(CalibrationProviderInvocation::prompt)
        .satisfiesExactly(
            prompt -> assertThat(prompt).contains("b1"), prompt -> assertThat(prompt).contains("b2"),
            prompt -> assertThat(prompt).contains("b3"), prompt -> assertThat(prompt).contains("b4"));
  }

  @Test
  void theParallelCasesLimitCapsTheSimultaneousCases() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareCases(runs, usage, budget, runId, casesOn("c1", "c2", "c3", "c4", "c5"));
    var probe = new StagedRepetitionRunnerTest.InFlightProbe(2);
    gatedProvider(gateway, probe);

    executorCases(runs, usage, gateway, budget, 2).execute(runId);

    assertThat(probe.peak()).isEqualTo(2);
    verify(runs, times(5)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
  }

  @Test
  void resultsAndProgressFollowTheCaseOrderNotTheCompletionOrder() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    var cases = casesOn("d1", "d2", "d3", "d4");
    prepareCases(runs, usage, budget, runId, cases);
    // El primer caso es el más lento y el último el más rápido: terminan al revés.
    delayedByCase(gateway, prompt -> prompt.contains("d1") ? 240 : prompt.contains("d2") ? 160
        : prompt.contains("d3") ? 80 : 10, new java.util.concurrent.atomic.AtomicInteger());

    executorCases(runs, usage, gateway, budget, 4).execute(runId);

    var order = org.mockito.Mockito.inOrder(runs);
    for (int index = 0; index < cases.size(); index++) {
      var id = cases.get(index).id();
      order.verify(runs).saveCase(eq(runId), org.mockito.ArgumentMatchers.argThat(
          (CalibrationRunRepository.Case saved) -> saved.id().equals(id)), any(), any());
      order.verify(runs).progress(runId, (index + 1) * 25);
    }
  }

  @Test
  void aFailingCaseDoesNotAffectTheOtherParallelCases() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareCases(runs, usage, budget, runId, casesOn("e1", "e2", "e3", "e4"));
    String ok = scoresJsonWith(85, 85);
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          var sent = invocation.getArgument(2, CalibrationProviderInvocation.class);
          if (sent.prompt().contains("e2")) {
            throw providerFailure(503);
          }
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });

    executorCases(runs, usage, gateway, budget, 4).execute(runId);

    // El caso 2 queda fallido, los otros tres se evalúan y se guardan, y la corrida no publica veredicto.
    verify(gateway, times(4)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs, times(3)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
    verify(runs, never()).finish(any(), anyBoolean(), any(), anyInt());
    verify(runs).fail(eq(runId), anyString(), anyString());
  }

  @Test
  void anUnexpectedFailureInAParallelCaseFailsTheRunLikeInSerial() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareCases(runs, usage, budget, runId, casesOn("f1", "f2", "f3"));
    String ok = scoresJsonWith(85, 85);
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          if (invocation.getArgument(2, CalibrationProviderInvocation.class).prompt().contains("f2")) {
            throw new IllegalStateException("falla inesperada");
          }
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });

    executorCases(runs, usage, gateway, budget, 3).execute(runId);

    verify(runs, never()).finish(any(), anyBoolean(), any(), anyInt());
    verify(runs).fail(eq(runId), anyString(), anyString());
  }

  @Test
  void aSpentTimeBudgetCutsTheCasesThatHaveNotStartedWhenCasesRunInParallel() throws Exception {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareCases(runs, usage, budget, runId, casesOn("g1", "g2", "g3", "g4"));
    var clock = new MutableClock();
    var timing = new ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties(30_000, 60_000L);
    String ok = scoresJsonWith(85, 85);
    var bothInFlight = new java.util.concurrent.CyclicBarrier(2);
    // Con 2 casos a la vez: los dos primeros arrancan juntos y consumen más que el tope (60 s) con el reloj falso.
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenAnswer(invocation -> {
          bothInFlight.await(5, java.util.concurrent.TimeUnit.SECONDS);
          clock.advance(Duration.ofSeconds(61));
          return new CalibrationProviderReply(ok, 10, 5, "fp");
        });

    executorCases(runs, usage, gateway, budget, 2, timing, clock).execute(runId);

    verify(gateway, times(2)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs, times(2)).saveCase(eq(runId), any(CalibrationRunRepository.Case.class), any(), any());
    verify(runs, never()).finish(any(), anyBoolean(), any(), anyInt());
    verify(runs).fail(eq(runId), eq("CALIBRATION_TIME_BUDGET_EXCEEDED"), anyString());
  }

  @Test
  void theQuotaIsStillReservedForCasesTimesRepetitionsWithParallelCases() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareCases(runs, usage, budget, runId, casesOn("h1", "h2", "h3"));
    delayedByCase(gateway, prompt -> 10, new java.util.concurrent.atomic.AtomicInteger());

    executorCases(runs, usage, gateway, budget, 3).execute(runId);

    var reservation = org.mockito.ArgumentCaptor.forClass(GatewayBudgetPort.ReservationRequest.class);
    verify(budget).reserve(reservation.capture());
    assertThat(reservation.getValue().calls()).isEqualTo(3);
    verify(budget).consume(any(), eq(new GatewayBudgetPort.Usage(3, 45L, CalibrationQuotaReservation.costOf(3))));
  }

  @Test
  void theDefaultCallTimeoutIsThirtySecondsWhenNotConfigured() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    scriptOutcomes(gateway, scoresJsonWith(85, 85));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 1)
        .execute(runId);

    var invocations = org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway, times(2)).invoke(any(UUID.class), any(CalibrationCredential.class), invocations.capture());
    assertThat(invocations.getAllValues())
        .allSatisfy(invocation -> assertThat(invocation.timeout()).isEqualTo(Duration.ofSeconds(90)));
  }

  @Test
  void eachRepetitionOfACaseUsesTheRunSeedPlusItsIndex() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    scriptReplies(gateway, scoresJsonWith(85, 85));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 3)
        .execute(runId);

    var sent = org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway, times(6)).invoke(any(UUID.class), any(CalibrationCredential.class), sent.capture());
    // Semilla base 42 del run: las tres repeticiones del primer caso llevan 42, 43 y 44.
    assertThat(sent.getAllValues().subList(0, 3))
        .extracting(invocation -> invocation.settings().seed())
        .containsExactlyInAnyOrder(42L, 43L, 44L);
  }

  @Test
  void theQuotaIsReservedForCasesTimesRepetitions() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    scriptReplies(gateway, scoresJsonWith(85, 85));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 3)
        .execute(runId);

    var reserved = org.mockito.ArgumentCaptor.forClass(GatewayBudgetPort.ReservationRequest.class);
    verify(budget).reserve(reserved.capture());
    // 2 casos × 3 repeticiones = 6 llamadas al proveedor.
    assertThat(reserved.getValue().calls()).isEqualTo(6);
  }

  @Test
  void withOneRepetitionEachCaseIsInvokedOnceWithTheRunSeed() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var budget = mock(GatewayBudgetPort.class);
    UUID runId = UUID.randomUUID();
    prepareRun(runs, usage, budget, runId);
    scriptReplies(gateway, scoresJsonWith(85, 85));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class), budget, 1)
        .execute(runId);

    var sent = org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway, times(2)).invoke(any(UUID.class), any(CalibrationCredential.class), sent.capture());
    assertThat(sent.getAllValues())
        .extracting(invocation -> invocation.settings().seed())
        .containsExactly(42L, 42L);
    var reserved = org.mockito.ArgumentCaptor.forClass(GatewayBudgetPort.ReservationRequest.class);
    verify(budget).reserve(reserved.capture());
    assertThat(reserved.getValue().calls()).isEqualTo(2);
  }

  @Test
  void standardRunSendsTheTeacherInstructionsToTheRunModel() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    UUID runId = UUID.randomUUID();
    var base = execution(runId, 42L);
    var execution = new CalibrationRunRepository.Execution(
        new CalibrationRunRepository.ExecutionSubject(base.run(), base.deployment()),
        new CalibrationRunRepository.ExecutionRubric(
            "Rubrica de prueba", "DEFAULT_INSTITUTIONAL", "Valorar la autonomía", List.of()),
        new CalibrationRunRepository.ExecutionScoring(uniformWeights(), Map.of()),
        new CalibrationRunRepository.ExecutionSample(List.of(aCase()), 42L));
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(base.deployment().credentialId());
    when(usage.get(base.deployment().credentialId())).thenReturn(Optional.of(credential));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 100, 50, "fp-xyz"));

    executorWithoutSkillSetup(runs, usage, gateway).execute(runId);

    var sent = org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway).invoke(eq(base.deployment().id()), any(CalibrationCredential.class),
        sent.capture());
    assertThat(sent.getValue().modelId()).isEqualTo("gpt-4o-mini");
    assertThat(sent.getValue().prompt())
        .contains("Rubrica de prueba\n\nINSTRUCCIONES DOCENTE:\n<prompt_docente>\nValorar la autonomía\n</prompt_docente>\n");
  }

  private CalibrationRunRepository.Execution standardExecutionOf(UUID runId) {
    var base = execution(runId, 42L);
    return new CalibrationRunRepository.Execution(
        new CalibrationRunRepository.ExecutionSubject(base.run(), base.deployment()),
        new CalibrationRunRepository.ExecutionRubric(
            "Rubrica de prueba", "DEFAULT_INSTITUTIONAL", "Valorar la autonomía", List.of()),
        new CalibrationRunRepository.ExecutionScoring(uniformWeights(), Map.of()),
        new CalibrationRunRepository.ExecutionSample(List.of(aCase()), 42L));
  }

  @Test
  void standardRunCalibratesWithTheCoursesActiveSkillsAndRecordsTheirVersion() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var skillRepository = mock(CalibrationEvaluatorSkillsPort.class);
    UUID runId = UUID.randomUUID();
    var execution = standardExecutionOf(runId);
    UUID courseId = execution.run().courseId();
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(skillRepository.findActiveCalibrationSkills(courseId)).thenReturn(List.of(
        new CalibrationEvaluatorSkill("niveles", "Niveles de Bloom", "Ante la duda, el nivel inferior.")));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 100, 50, "fp-xyz"));

    executor(runs, usage, gateway, skillRepository, budgetFor(courseId)).execute(runId);

    var sent = org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway).invoke(eq(execution.deployment().id()), any(CalibrationCredential.class), sent.capture());
    assertThat(sent.getValue().prompt())
        .contains("HABILIDADES TÉCNICAS ACTIVADAS PARA EL ANÁLISIS")
        .contains("Ante la duda, el nivel inferior.");
    verify(skillRepository).saveCalibrationSkillsVersion(eq(runId), anyString());
  }

  @Test
  void standardRunWhoseSkillsChangedDuringTheRunFinishesWithoutExpiringOrAnnouncing() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var skillRepository = mock(CalibrationEvaluatorSkillsPort.class);
    UUID runId = UUID.randomUUID();
    var execution = standardExecutionOf(runId);
    UUID courseId = execution.run().courseId();
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(skillRepository.findActiveCalibrationSkills(courseId)).thenReturn(List.of(
        new CalibrationEvaluatorSkill("niveles", "Niveles de Bloom", "Ante la duda, el nivel inferior.")));
    when(skillRepository.findCalibrationSkillsVersion(runId)).thenReturn(Optional.of("stale-version"));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 100, 50, "fp-xyz"));
    when(runs.finish(eq(runId), eq(true), any(), anyInt())).thenReturn(true);

    executor(runs, usage, gateway, skillRepository, budgetFor(courseId)).execute(runId);

    verify(runs).finish(eq(runId), eq(true), any(), anyInt());
    verify(runs, never()).expire(any(), any());
    verify(events, never()).publish(any(), any());
  }

  @Test
  void explainsWhyARunThatFinishedDoesNotMeetPar14() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(40), 10, 5, null));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).finish(eq(runId), eq(false), any(), anyInt());
    verify(runs)
        .recordVerdict(
            eq(runId),
            eq("PAR14_NOT_MET"),
            org.mockito.ArgumentMatchers.contains("El modelo gpt-4o-mini no alcanzó la precisión requerida"));
  }

  @Test
  void parsesLowercaseDimensionsInsideMarkdownWrappers() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, null);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));
    String wrapped =
        "```json\n"
            + envelope(PROFILE_HASH,
                unit("autonomy", 85), unit("clarity", 85), unit("progression", 85),
                unit("compliance", 85), unit("efficiency", 85)) + "\n"
            + "```";
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(wrapped, 5, 2, null));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).recordInference(eq(runId), anyString(), isNull());
    verify(runs).finish(eq(runId), eq(true), any(), anyInt());
  }

  @Test
  void mapsAMalformedModelResponseToMalformedDiagnostic() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply("no es json", 0, 0, null));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs)
        .fail(eq(runId), eq("MALFORMED_MODEL_RESPONSE"), org.mockito.ArgumentMatchers.contains("caso 1 de"));
  }

  @Test
  void rejectsAnOutOfRangeProviderScore() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 1L);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));
    String outOfRange =
        "{\"AUTONOMY\":85,\"CLARITY\":85,\"PROGRESSION\":85,\"COMPLIANCE\":999,\"EFFICIENCY\":85}";
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(outOfRange, 0, 0, null));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).fail(eq(runId), eq("MALFORMED_MODEL_RESPONSE"), anyString());
  }

  @Test
  void mapsProviderRateLimitToItsDiagnostic() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 1L);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException(
            "PROVIDER_HTTP_429", "redactado", null,
            ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.http(429)));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).fail(eq(runId), eq("PROVIDER_RATE_LIMIT"), anyString());
  }

  @Test
  void mapsProviderHttpErrorToUnavailableDiagnostic() {
    var gateway = provider();
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 1L);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException(
            "PROVIDER_HTTP_503", "redactado", null,
            ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.http(503)));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).fail(eq(runId), eq("PROVIDER_UNAVAILABLE"), anyString());
  }

  @Test
  void mapsConnectionFailureToItsDiagnostic() {
    var gateway = provider();
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 1L);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException(
            "PROVIDER_CONNECTION_FAILED", "redactado", null,
            ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.of(
                ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.TRANSPORT_FAILURE)));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).fail(eq(runId), eq("PROVIDER_CONNECTION_FAILED"), anyString());
  }

  @Test
  void fallsBackToTheGenericDiagnosticForUnknownFailures() {
    var gateway = provider();
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 1L);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenThrow(new IllegalStateException("boom"));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).fail(eq(runId), eq("CALIBRATION_EXECUTION_FAILED"), anyString());
  }

  @Test
  void failsWhenTheDeploymentCredentialIsNotActive() {
    var gateway = provider();
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
        UUID runId = UUID.randomUUID();
    var execution = execution(runId, 1L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.empty());

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).fail(eq(runId), eq("CALIBRATION_EXECUTION_FAILED"), anyString());
  }

  @Test
  void failsWhenAnEmptyGoldenSetIsProvided() {
    var gateway = provider();
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
        UUID runId = UUID.randomUUID();
    var execution =
        new CalibrationRunRepository.Execution(
            new CalibrationRunRepository.Run(runId, "RUNNING", 0),
            new CalibrationRunRepository.Deployment(
                UUID.randomUUID(), UUID.randomUUID(), "openai-compatible", "gpt-4o-mini"),
            uniformWeights(),
            "Rubrica",
            List.of(),
            1L);
    when(runs.execution(runId)).thenReturn(execution);
    var credential = activeCredential(execution.deployment().credentialId());
    when(usage.get(execution.deployment().credentialId())).thenReturn(Optional.of(credential));

    executorWithoutSkillSetup(runs, usage, gateway)
        .execute(runId);

    verify(runs).fail(eq(runId), eq("CALIBRATION_EXECUTION_FAILED"), anyString());
  }

  @Test
  void execute_modularCustomFlow_injectsActiveSkillsAndUserPromptAndParsesDynamicScores() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var skillRepository =
        mock(CalibrationEvaluatorSkillsPort.class);
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    UUID caseId = UUID.randomUUID();
    var executor = executor(runs, usage, gateway, skillRepository, budgetFor(courseId));

    CalibrationRunRepository.Run run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, courseId, "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), deploymentId),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", java.time.Instant.now(), null, null, null, null));
    CalibrationRunRepository.Deployment deployment =
        new CalibrationRunRepository.Deployment(
            deploymentId, credentialId, "openai-compatible", "gpt-4o-mini");

    var credential = activeCredential(credentialId);
    when(usage.get(credentialId)).thenReturn(Optional.of(credential));

    com.fasterxml.jackson.databind.node.ArrayNode transcript = json.createArrayNode();
    com.fasterxml.jackson.databind.node.ObjectNode context = json.createObjectNode();
    Map<String, Integer> dynamicHuman = Map.of("code_quality", 80, "test_runner", 90);
    CalibrationRunRepository.Case c =
        new CalibrationRunRepository.Case(caseId, transcript, context, Map.of(), dynamicHuman);

    List<String> dimensionKeys = List.of("code_quality", "test_runner");
    Map<String, java.math.BigDecimal> dynamicWeights = Map.of(
        "code_quality", new java.math.BigDecimal("60"), "test_runner", new java.math.BigDecimal("40"));

    CalibrationRunRepository.Execution execution =
        new CalibrationRunRepository.Execution(
            new CalibrationRunRepository.ExecutionSubject(run, deployment),
            new CalibrationRunRepository.ExecutionRubric(
                "Rúbrica modular",
                "MODULAR_CUSTOM",
                "Enfocarse en buenas prácticas de clean code",
                dimensionKeys),
            new CalibrationRunRepository.ExecutionScoring(Map.of(), dynamicWeights),
            new CalibrationRunRepository.ExecutionSample(List.of(c), 0L));
    when(runs.execution(runId)).thenReturn(execution);

    CalibrationEvaluatorSkill
        activeSkill =
            new CalibrationEvaluatorSkill("code_quality", "Revisor de Calidad",
                "Evaluar legibilidad y modularidad estricta.");
    when(skillRepository.findActiveCalibrationSkills(courseId)).thenReturn(List.of(activeSkill));

    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(
            new CalibrationProviderReply(
                "```json\n" + envelope(
                    ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash.sha256(
                        "Rúbrica modular\ngpt-4o-mini"),
                    unit("code_quality", 85), unit("test_runner", 90)) + "\n```",
                120, 60, "fp-2"));

    executor.execute(runId);

    verify(skillRepository).findActiveCalibrationSkills(courseId);
    verify(skillRepository).saveCalibrationSkillsVersion(eq(runId), anyString());

    org.mockito.ArgumentCaptor<CalibrationProviderInvocation> invocationCaptor =
        org.mockito.ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(gateway).invoke(any(UUID.class), any(CalibrationCredential.class),
        invocationCaptor.capture());
    assertThat(invocationCaptor.getValue().modelId()).isEqualTo("gpt-4o-mini");
    String sentPrompt = invocationCaptor.getValue().prompt();
    assertThat(sentPrompt)
        .contains("INSTRUCCIONES DOCENTE:\n<prompt_docente>\nEnfocarse en buenas prácticas de clean code");
    assertThat(sentPrompt).contains("HABILIDADES TÉCNICAS ACTIVADAS PARA EL ANÁLISIS:");
    assertThat(sentPrompt).contains("<habilidad>\nNombre: Revisor de Calidad\nInstrucciones:\n"
        + "Evaluar legibilidad y modularidad estricta.\n</habilidad>");
    assertThat(sentPrompt).contains("Rúbrica modular");

    verify(runs)
        .saveCaseModular(
            eq(runId),
            eq(c),
            eq(Map.of("code_quality", 85, "test_runner", 90)),
            eq(dynamicWeights));
    verify(runs).finish(eq(runId), eq(true), any(java.math.BigDecimal.class), anyInt());
    verify(runs, org.mockito.Mockito.never()).expire(eq(runId), anyString());
  }


  /** Rúbrica modular con claves libres y k=3: la nota dinámica guardada y juzgada es la mediana. */
  @Test
  void aModularCaseSavesAndJudgesTheMedianOfItsThreeRepetitions() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    var c = modularCase();
    prepareModularRun(runs, usage, runId, courseId, c);
    // code_quality: 60, 80 y 70 en las tres repeticiones; test_runner fijo en 90.
    scriptReplies(gateway, modularScores(60), modularScores(80), modularScores(70));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class),
        budgetFor(courseId), 3).execute(runId);

    verify(gateway, times(3)).invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class));
    verify(runs).saveCaseModular(eq(runId), eq(c),
        eq(Map.of("code_quality", 70, "test_runner", 90)), eq(MODULAR_WEIGHTS));
    // Humano 70/90 contra la mediana 70/90: el juicio pasa; con 60 u 80 no habría pasado.
    verify(runs).finish(eq(runId), eq(true), any(java.math.BigDecimal.class), anyInt());
    verify(runs, never()).fail(any(), any(), any());
  }

  /** Rúbrica modular con k=3 y una repetición malformada: se descarta y la mediana usa las otras dos. */
  @Test
  void aMalformedModularRepetitionIsDiscardedAndTheMedianUsesTheOtherTwo() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    var c = modularCase();
    prepareModularRun(runs, usage, runId, courseId, c);
    // code_quality: 60, respuesta malformada y 80. La mediana de las dos válidas es 70.
    scriptReplies(gateway, modularScores(60), "no es json", modularScores(80));

    executorWithRepetitions(runs, usage, gateway, mock(CalibrationEvaluatorSkillsPort.class),
        budgetFor(courseId), 3).execute(runId);

    verify(runs).saveCaseModular(eq(runId), eq(c),
        eq(Map.of("code_quality", 70, "test_runner", 90)), eq(MODULAR_WEIGHTS));
    verify(runs).finish(eq(runId), eq(true), any(java.math.BigDecimal.class), anyInt());
    verify(runs, never()).fail(any(), any(), any());
    // Las tres llamadas se cobran, también la malformada.
    verify(usage, times(3)).recordUsage(any(UUID.class), eq("EVALUATION"), eq(10), eq(5));
  }

  private static final String MODULAR_PROFILE_HASH =
      ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash.sha256("Rúbrica modular\ngpt-4o-mini");

  private static final Map<String, java.math.BigDecimal> MODULAR_WEIGHTS = Map.of(
      "code_quality", new java.math.BigDecimal("60"), "test_runner", new java.math.BigDecimal("40"));

  /** Respuesta modular con code_quality en {@code codeQuality} y test_runner en 90. */
  private String modularScores(int codeQuality) {
    return envelope(MODULAR_PROFILE_HASH, unit("code_quality", codeQuality), unit("test_runner", 90));
  }

  /** Caso modular con notas humanas code_quality 70 y test_runner 90. */
  private CalibrationRunRepository.Case modularCase() {
    return new CalibrationRunRepository.Case(UUID.randomUUID(), json.createArrayNode(),
        json.createObjectNode(), Map.of(), Map.of("code_quality", 70, "test_runner", 90));
  }

  /** Deja la corrida modular de un solo caso lista para ejecutar, con credencial activa. */
  private void prepareModularRun(CalibrationRunRepository runs, ProviderCredentialRepository usage,
      UUID runId, UUID courseId, CalibrationRunRepository.Case c) {
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    CalibrationRunRepository.Run run = new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, courseId, "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), deploymentId),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", java.time.Instant.now(), null, null, null, null));
    CalibrationRunRepository.Deployment deployment = new CalibrationRunRepository.Deployment(
        deploymentId, credentialId, "openai-compatible", "gpt-4o-mini");
    when(usage.get(credentialId)).thenReturn(Optional.of(activeCredential(credentialId)));
    when(runs.execution(runId)).thenReturn(new CalibrationRunRepository.Execution(
        new CalibrationRunRepository.ExecutionSubject(run, deployment),
        new CalibrationRunRepository.ExecutionRubric("Rúbrica modular", "MODULAR_CUSTOM",
            "Enfocarse en buenas prácticas de clean code", List.of("code_quality", "test_runner")),
        new CalibrationRunRepository.ExecutionScoring(Map.of(), MODULAR_WEIGHTS),
        new CalibrationRunRepository.ExecutionSample(List.of(c), 0L)));
  }

  @Test
  void execute_modularRun_whenTheCourseChangedItsSkillsDuringTheRun_finishesItWithoutExpiring() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var skillRepository =
        mock(CalibrationEvaluatorSkillsPort.class);
    UUID runId = UUID.randomUUID();
    UUID courseId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    UUID caseId = UUID.randomUUID();
    var executor = executor(runs, usage, gateway, skillRepository, budgetFor(courseId));

    CalibrationRunRepository.Run run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, courseId, "COURSE"),
        new CalibrationRunRepository.RunProgress("RUNNING", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), deploymentId),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", java.time.Instant.now(), null, null, null, null));
    CalibrationRunRepository.Deployment deployment =
        new CalibrationRunRepository.Deployment(
            deploymentId, credentialId, "openai-compatible", "gpt-4o-mini");

    var credential = activeCredential(credentialId);
    when(usage.get(credentialId)).thenReturn(Optional.of(credential));

    com.fasterxml.jackson.databind.node.ArrayNode transcript = json.createArrayNode();
    com.fasterxml.jackson.databind.node.ObjectNode context = json.createObjectNode();
    Map<String, Integer> dynamicHuman = Map.of("code_quality", 80, "test_runner", 90);
    CalibrationRunRepository.Case c =
        new CalibrationRunRepository.Case(caseId, transcript, context, Map.of(), dynamicHuman);

    List<String> dimensionKeys = List.of("code_quality", "test_runner");
    Map<String, java.math.BigDecimal> dynamicWeights =
        Map.of(
            "code_quality", java.math.BigDecimal.valueOf(60),
            "test_runner", java.math.BigDecimal.valueOf(40));

    CalibrationRunRepository.Execution execution =
        new CalibrationRunRepository.Execution(
            new CalibrationRunRepository.ExecutionSubject(run, deployment),
            new CalibrationRunRepository.ExecutionRubric(
                "Rúbrica modular",
                "MODULAR_CUSTOM",
                "Enfocarse en buenas prácticas de clean code",
                dimensionKeys),
            new CalibrationRunRepository.ExecutionScoring(Map.of(), dynamicWeights),
            new CalibrationRunRepository.ExecutionSample(List.of(c), 0L));
    when(runs.execution(runId)).thenReturn(execution);

    CalibrationEvaluatorSkill
        activeSkill =
            new CalibrationEvaluatorSkill("code_quality", "Revisor de Calidad",
                "Evaluar legibilidad y modularidad estricta.");
    when(skillRepository.findActiveCalibrationSkills(courseId)).thenReturn(List.of(activeSkill));
    when(skillRepository.findCalibrationSkillsVersion(runId))
        .thenReturn(java.util.Optional.of("stale-version"));

    String runProfileHash = ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ProfileHash.sha256(
        execution.rubric() + "\n" + execution.deployment().modelId());
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(
            envelope(runProfileHash, unit("code_quality", 85), unit("test_runner", 90)),
            120, 60, "fp-2"));
    when(runs.finish(eq(runId), eq(true), any(java.math.BigDecimal.class), anyInt()))
        .thenReturn(true);

    executor.execute(runId);

    verify(runs).finish(eq(runId), eq(true), any(java.math.BigDecimal.class), anyInt());
    // No expira: queda terminada y marcada como desactualizada; no se anuncia un
    // resultado que no se puede activar.
    verify(runs, never()).expire(any(), any());
    verify(events, never()).publish(any(), any());
  }
  @Test
  void parseScoresModular_validatesKeysAndNumberRanges() {
    var executor =
        executor(mock(CalibrationRunRepository.class), mock(ProviderCredentialRepository.class),
            provider(), mock(CalibrationEvaluatorSkillsPort.class), mock(GatewayBudgetPort.class));
    List<String> keys = List.of("dim1", "dim2");

    Map<String, Integer> scores =
        executor.parseScoresModular("{\"dim1\": 75, \"dim2\": 100}", keys);
    assertThat(scores).containsEntry("dim1", 75).containsEntry("dim2", 100);

    assertThatThrownBy(() -> executor.parseScoresModular("{\"dim1\": 75}", keys))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () -> executor.parseScoresModular("{\"dim1\":75,\"dim2\":80}", keys, "profile-123"))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> executor.parseScoresModular("{\"dim1\": -1, \"dim2\": 50}", keys))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(() -> executor.parseScoresModular("{\"dim1\": 101, \"dim2\": 50}", keys))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () -> executor.parseScoresModular("{\"dim1\": \"not-a-number\", \"dim2\": 50}", keys))
        .isInstanceOf(IllegalArgumentException.class);
  }

  /** Ejecutor con el puerto de activación automática, para probar el disparo tras el cierre. */
  private RealCalibrationExecutor executorWithActivation(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      GatewayBudgetPort budget,
      CalibrationAutoActivationPort activation) {
    CalibrationRunExecutionPort port = runPort(runs);
    return new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), budget, configuredThresholds(),
            new CalibrationRepetitionProperties(1, 15, 5, 4096, 1)),
        new CalibrationOutcomeHandlers(new CalibrationResultPublisher(port, events, new CorrelationFactory()),
            promotion, activation, null),
        null);
  }

  /** Como {@link #executorWithActivation} pero con la activación de las corridas propias de un desafío. */
  private RealCalibrationExecutor executorWithChallengeActivation(
      CalibrationRunRepository runs,
      ProviderCredentialRepository usage,
      CalibrationProviderPort gateway,
      GatewayBudgetPort budget,
      CalibrationAutoActivationPort activation,
      ChallengeRunActivationService challengeActivation) {
    CalibrationRunExecutionPort port = runPort(runs);
    return new RealCalibrationExecutor(port, credentialPort(usage), gateway,
        new CalibrationExecutorDependencies(json, new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)),
            mock(CalibrationEvaluatorSkillsPort.class), budget, configuredThresholds(),
            new CalibrationRepetitionProperties(1, 15, 5, 4096, 1)),
        new CalibrationOutcomeHandlers(new CalibrationResultPublisher(port, events, new CorrelationFactory()),
            promotion, activation, challengeActivation),
        null);
  }

  @Test
  void aPassedChallengeRunIsActivatedForItsChallengeAndNeverAsTheCourseCalibration() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var activation = mock(CalibrationAutoActivationPort.class);
    var challengeActivation = mock(ChallengeRunActivationService.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 10, 5, "fp"));
    when(challengeActivation.handles(execution.courseId(), runId)).thenReturn(true);

    executorWithChallengeActivation(runs, usage, gateway, budgetFor(execution.courseId()), activation,
        challengeActivation).execute(runId);

    verify(challengeActivation, times(1)).activateApproved(execution.courseId(), runId);
    verify(activation, never()).activateIfCurrent(any(), any());
  }

  @Test
  void aPassedCourseRunStillGoesThroughTheCourseActivationWhenChallengeActivationIsPresent() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var activation = mock(CalibrationAutoActivationPort.class);
    var challengeActivation = mock(ChallengeRunActivationService.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 10, 5, "fp"));

    executorWithChallengeActivation(runs, usage, gateway, budgetFor(execution.courseId()), activation,
        challengeActivation).execute(runId);

    verify(activation, times(1)).activateIfCurrent(execution.courseId(), runId);
    verify(challengeActivation, never()).activateApproved(any(), any());
  }

  @Test
  void aPassedCourseRunIsActivatedAutomaticallyOnce() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var activation = mock(CalibrationAutoActivationPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 10, 5, "fp"));

    executorWithActivation(runs, usage, gateway, budgetFor(execution.courseId()), activation)
        .execute(runId);

    verify(activation, times(1)).activateIfCurrent(execution.courseId(), runId);
  }

  @Test
  void aFailedCourseRunIsNeverActivated() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var activation = mock(CalibrationAutoActivationPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L);
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(5), 10, 5, "fp"));

    executorWithActivation(runs, usage, gateway, budgetFor(execution.courseId()), activation)
        .execute(runId);

    verify(activation, never()).activateIfCurrent(any(), any());
  }

  @Test
  void aPassedPlatformRunIsNotActivatedAsACourseCalibration() {
    var runs = mock(CalibrationRunRepository.class);
    var usage = mock(ProviderCredentialRepository.class);
    var gateway = provider();
    var activation = mock(CalibrationAutoActivationPort.class);
    UUID runId = UUID.randomUUID();
    var execution = execution(runId, 42L, "PLATFORM", UUID.randomUUID());
    when(runs.execution(runId)).thenReturn(execution);
    when(usage.get(execution.deployment().credentialId()))
        .thenReturn(Optional.of(activeCredential(execution.deployment().credentialId())));
    when(gateway.invoke(any(UUID.class), any(CalibrationCredential.class),
        any(CalibrationProviderInvocation.class)))
        .thenReturn(new CalibrationProviderReply(scoresJson(85), 10, 5, "fp"));

    executorWithActivation(runs, usage, gateway, budgetFor(execution.courseId()), activation)
        .execute(runId);

    verify(activation, never()).activateIfCurrent(any(), any());
  }
}
