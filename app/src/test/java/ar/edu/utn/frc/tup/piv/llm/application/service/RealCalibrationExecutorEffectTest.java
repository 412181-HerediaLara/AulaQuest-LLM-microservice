package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationEffectProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEffectPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Cada calibración de curso evalúa también los mismos casos sin el paquete docente y
 * mide si el paquete acerca al evaluador a la referencia. */
class RealCalibrationExecutorEffectTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final List<String> KEYS = List.of("autonomy", "clarity", "progression", "compliance", "efficiency");
  private static final List<Integer> ANCHORS = List.of(25, 60, 90);
  private static final List<String> MODULAR_KEYS = List.of("Alpha", "Beta");
  private static final String TEACHER_HEADER = "INSTRUCCIONES DOCENTE:";

  private final UUID runId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private final UUID deploymentA = UUID.randomUUID();
  private final UUID deploymentB = UUID.randomUUID();
  private final UUID deploymentArbiter = UUID.randomUUID();
  private final UUID reservation = UUID.randomUUID();
  private final CalibrationRunExecutionPort runs = mock(CalibrationRunExecutionPort.class);
  private final CalibrationCredentialPort credentials = mock(CalibrationCredentialPort.class);
  private final CalibrationResultPublisher publisher = mock(CalibrationResultPublisher.class);
  private final CalibrationTeamResolver resolver = mock(CalibrationTeamResolver.class);
  private final GatewayBudgetPort budget = mock(GatewayBudgetPort.class);
  private final List<String> promptsWith = new CopyOnWriteArrayList<>();
  private final List<String> promptsWithout = new CopyOnWriteArrayList<>();
  private final MemoryPort port = new MemoryPort();
  private final ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort rules =
      mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.class);
  /** Nivel y nota que contesta el equipo con el paquete y sin él. */
  private String answerWith = "medium:60";
  private String answerWithout = "high:90";
  private boolean withoutFails;
  private boolean modular;
  private RealCalibrationExecutor executor;

  /** Guarda las respuestas "sin" y el efecto en memoria. */
  private static class MemoryPort implements CalibrationEffectPort {
    final Map<String, Baseline> baselines = new ConcurrentHashMap<>();
    final List<CalibrationEffect.Result> effects = new CopyOnWriteArrayList<>();
    final List<CalibrationEffect.Result> newCasesEffects = new CopyOnWriteArrayList<>();

    @Override
    public Map<String, Baseline> findBaselines(UUID runId, Collection<String> hashes) {
      Map<String, Baseline> found = new LinkedHashMap<>();
      hashes.stream().filter(baselines::containsKey).forEach(hash -> found.put(hash, baselines.get(hash)));
      return found;
    }

    @Override
    public void saveBaseline(UUID runId, String hash, Baseline baseline) {
      baselines.putIfAbsent(hash, baseline);
    }

    @Override
    public void recordEffect(UUID runId, CalibrationEffect.Result effect) {
      effects.add(effect);
    }

    @Override
    public void recordNewCasesEffect(UUID runId, CalibrationEffect.Result effect) {
      newCasesEffects.add(effect);
    }
  }

  private static String team(String answer) {
    return team(answer, KEYS);
  }

  private static String team(String answer, List<String> keys) {
    String[] parts = answer.split(":");
    List<String> items = new ArrayList<>();
    for (String key : keys) {
      items.add("{\"unitId\":\"" + key.toLowerCase(java.util.Locale.ROOT) + "\",\"level\":\"" + parts[0] + "\",\"score\":" + parts[1]
          + ",\"citation\":{\"turn\":0,\"text\":\"cita de " + key + "\"}}");
    }
    return "{\"schemaVersion\":\"team-1.0\",\"dimensions\":[" + String.join(",", items) + "]}";
  }

  // Respuesta de A solo, sin equipo (corrida institucional).
  private static String single(String answer) {
    String score = answer.split(":")[1];
    return "{\"schemaVersion\":\"1.0\",\"scores\":[" + String.join(",", KEYS.stream()
        .map(key -> "{\"unitId\":\"" + key + "\",\"score\":" + score + "}").toList()) + "]}";
  }

  private CalibrationProviderPort provider() {
    return new CalibrationProviderPort() {
      @Override
      public CalibrationProviderReply invoke(UUID deploymentId, CalibrationCredential credential,
          CalibrationProviderInvocation invocation) {
        boolean withPackage = invocation.prompt().contains(TEACHER_HEADER);
        if (withPackage) {
          promptsWith.add(invocation.prompt());
        } else {
          promptsWithout.add(invocation.prompt());
          if (withoutFails) {
            throw new ProviderException("PROVIDER_DOWN", "caído", null,
                ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
          }
        }
        String answer = withPackage ? answerWith : answerWithout;
        String text = invocation.prompt().contains("team-1.0") ? team(answer, modular ? MODULAR_KEYS : KEYS)
            : single(answer);
        return new CalibrationProviderReply(text, 100, 50, "fp");
      }

      @Override
      public CalibrationModelCapabilities capabilitiesFor(String providerKey, String modelId) {
        return capabilities();
      }
    };
  }

  private static CalibrationModelCapabilities capabilities() {
    return new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, false),
        new CalibrationModelCapabilities.Features(false, false, true, true));
  }

  private static CalibrationCredential credential(UUID id) {
    return new CalibrationCredential(new CalibrationCredential.Identity(id, "openai-compatible", "k"),
        new CalibrationCredential.Secrets(new byte[0], new byte[0], "***"),
        new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()));
  }

  private CalibrationTeam.Member member(UUID deployment, String model) {
    return new CalibrationTeam.Member(deployment, credential(UUID.randomUUID()), "openai-compatible", model, "v1",
        capabilities());
  }

  private static CalibrationCase modularCaseOf(String text, int human) {
    return new CalibrationCase(UUID.randomUUID(),
        JSON.createArrayNode().add(JSON.createObjectNode().put("role", "STUDENT").put("content", text)),
        JSON.createObjectNode().put("topic", "colas"), Map.of(),
        Map.of("Alpha", human, "Beta", human));
  }

  private CalibrationRunExecution modularExecution(List<CalibrationCase> cases) {
    return new CalibrationRunExecution(
        new CalibrationRunExecution.RunContext(new CalibrationRunExecution.CalibrationRun(runId, courseId, "COURSE"),
            new CalibrationRunExecution.CalibrationDeployment(deploymentA, UUID.randomUUID(), "openai-compatible",
                "deepseek")),
        new CalibrationRunExecution.Content("Rubrica modular", "MODULAR", "Sé estricto con la autonomía",
            MODULAR_KEYS, cases),
        new CalibrationRunExecution.Scoring(Map.of(),
            Map.of("Alpha", BigDecimal.valueOf(50), "Beta", BigDecimal.valueOf(50)),
            Map.of("Alpha", ANCHORS, "Beta", ANCHORS)),
        new CalibrationRunExecution.Inference(7L));
  }

  private static CalibrationCase caseOf(String text, int human) {
    Map<Dimension, Integer> scores = new EnumMap<>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      scores.put(dimension, human);
    }
    return new CalibrationCase(UUID.randomUUID(),
        JSON.createArrayNode().add(JSON.createObjectNode().put("role", "STUDENT").put("content", text)),
        JSON.createObjectNode().put("topic", "colas"), scores, Map.of());
  }

  private CalibrationRunExecution execution(String stage, List<CalibrationCase> cases) {
    Map<Dimension, Integer> weights = new EnumMap<>(Dimension.class);
    Map<String, List<Integer>> anchors = new LinkedHashMap<>();
    for (Dimension dimension : Dimension.values()) {
      weights.put(dimension, 20);
      anchors.put(dimension.name(), ANCHORS);
    }
    return new CalibrationRunExecution(
        new CalibrationRunExecution.RunContext(new CalibrationRunExecution.CalibrationRun(runId, courseId, stage),
            new CalibrationRunExecution.CalibrationDeployment(deploymentA, UUID.randomUUID(), "openai-compatible",
                "deepseek")),
        new CalibrationRunExecution.Content("Rubrica de prueba", null, "Sé estricto con la autonomía", List.of(),
            cases),
        new CalibrationRunExecution.Scoring(weights, Map.of(), anchors),
        new CalibrationRunExecution.Inference(7L));
  }

  private void build(CalibrationEffectProperties effectProperties) {
    var properties = new CalibrationRepetitionProperties(5, 15, 1, 4096, 1);
    var policy = new CalibrationInferencePolicy(properties, CalibrationTimingProperties.defaults(),
        new StagedScoringProperties(2, 5, 10, 20));
    var thresholds = new CalibrationThresholds(new CalibrationVerdictProperties(BigDecimal.valueOf(5), 10, 20,
        CalibrationVerdictProperties.Mode.LEVELS, CalibrationVerdictProperties.Levels.defaults()));
    when(credentials.get(any())).thenAnswer(call -> Optional.of(credential(call.getArgument(0))));
    when(runs.loadReusedCases(runId)).thenReturn(Map.of());
    when(runs.loadEffectiveProfile(runId)).thenReturn(Optional.empty());
    when(budget.reserve(any())).thenReturn(new BudgetReservation(reservation, ModelFunction.EVALUATOR,
        LocalDate.now(), null, runId, courseId, BudgetReservation.Status.HELD, 2, 8_000, 0.0, Instant.now(),
        Instant.now().plusSeconds(300)));
    when(resolver.resolve(courseId)).thenReturn(
        new CalibrationTeam(member(deploymentB, "luna"), member(deploymentArbiter, "qwen")));
    executor = new RealCalibrationExecutor(runs, credentials, provider(),
        new CalibrationExecutorDependencies(JSON, policy, mock(CalibrationEvaluatorSkillsPort.class), budget,
            thresholds, properties),
        publisher, mock(CalibratedEvaluatorPromotion.class));
    executor.setTeamResolver(resolver);
    var measurer = new CalibrationEffectMeasurer(port, effectProperties, JSON);
    measurer.setRules(rules);
    executor.setEffect(measurer);
  }

  @BeforeEach
  void defaults() {
    build(CalibrationEffectProperties.defaults());
  }

  private void run(String stage, List<CalibrationCase> cases) {
    when(runs.loadExecution(runId)).thenReturn(execution(stage, cases));
    executor.execute(runId);
  }

  private void run(List<CalibrationCase> cases) {
    run("COURSE", cases);
  }

  private int reservedCalls() {
    var request = ArgumentCaptor.forClass(GatewayBudgetPort.ReservationRequest.class);
    verify(budget).reserve(request.capture());
    return request.getValue().calls();
  }

  @Test
  void evaluatesTheSameCasesWithoutThePackageAndReportsThatThePackageGetsCloserToTheReference() {
    run(List.of(caseOf("case-1", 60)));

    // Sin paquete no hay instrucciones del docente: solo la rúbrica base.
    assertThat(promptsWith).isNotEmpty().allMatch(prompt -> prompt.contains("Sé estricto con la autonomía"));
    assertThat(promptsWithout).isNotEmpty()
        .allMatch(prompt -> !prompt.contains("Sé estricto") && prompt.contains("Rubrica de prueba")
            && prompt.contains("case-1") && prompt.contains("team-1.0"));
    assertThat(port.effects).hasSize(1);
    var effect = port.effects.get(0);
    assertThat(effect.verdict()).isEqualTo(CalibrationEffect.Verdict.ACERCA);
    assertThat(effect.withPackage().distance()).isEqualByComparingTo("0");
    assertThat(effect.withoutPackage().distance()).isEqualByComparingTo("30");
    assertThat(effect.difference()).isEqualByComparingTo("-30");
    assertThat(effect.withPackage().levelAgreement()).isEqualByComparingTo("1");
    assertThat(effect.withoutPackage().levelAgreement()).isEqualByComparingTo("0");
  }

  @Test
  void theEffectIsAlsoMeasuredWithoutTheCasesTheNewRulesWereBornFrom() {
    // Con el paquete acierta el caso de origen de la regla y falla el otro; sin él, al revés.
    var origin = caseOf("case-1", 60);
    var other = caseOf("case-2", 90);
    when(rules.newRuleOriginCases(runId, courseId)).thenReturn(java.util.Set.of(origin.id()));

    run(List.of(origin, other));

    assertThat(port.effects.get(0).verdict()).isEqualTo(CalibrationEffect.Verdict.SIN_EFECTO);
    assertThat(port.newCasesEffects).hasSize(1);
    var newCases = port.newCasesEffects.get(0);
    assertThat(newCases.verdict()).isEqualTo(CalibrationEffect.Verdict.ALEJA);
    assertThat(newCases.withPackage().distance()).isEqualByComparingTo("30");
    assertThat(newCases.withoutPackage().distance()).isEqualByComparingTo("0");
  }

  @Test
  void withoutNewRulesOrWhenEveryCaseIsTheOriginOfOneThereIsNoSeparateEffect() {
    run(List.of(caseOf("case-1", 60)));
    assertThat(port.newCasesEffects).isEmpty();

    port.effects.clear();
    var only = caseOf("case-1", 60);
    when(rules.newRuleOriginCases(runId, courseId)).thenReturn(java.util.Set.of(only.id()));
    run(List.of(only));
    assertThat(port.effects).isNotEmpty();
    assertThat(port.newCasesEffects).isEmpty();
  }

  @Test
  void theWithoutRunNeverChangesTheStoredCasesOrTheVerdictOfTheCalibration() {
    run(List.of(caseOf("case-1", 60)));

    var saved = ArgumentCaptor.forClass(Map.class);
    verify(runs).saveCase(eq(runId), any(), saved.capture(), any(), any());
    assertThat(saved.getValue().get(Dimension.AUTONOMY)).isEqualTo(60);
    var metrics = ArgumentCaptor.forClass(CalibrationMetrics.Result.class);
    verify(publisher).completeAndPublish(eq(runId), eq(courseId), metrics.capture(), any());
    assertThat(metrics.getValue().passed()).isTrue();
    verify(runs, never()).recordVerdict(any(), any(), any());
  }

  @Test
  void aPackageThatMakesNoDifferenceIsReportedAsWithoutEffect() {
    answerWithout = "medium:60";

    run(List.of(caseOf("case-1", 60)));

    assertThat(port.effects.get(0).verdict()).isEqualTo(CalibrationEffect.Verdict.SIN_EFECTO);
    assertThat(port.effects.get(0).difference()).isEqualByComparingTo("0");
  }

  @Test
  void aPackageThatMovesTheEvaluatorAwayFromTheReferenceIsReportedAsAleja() {
    answerWith = "high:90";
    answerWithout = "medium:60";

    run(List.of(caseOf("case-1", 60)));

    assertThat(port.effects.get(0).verdict()).isEqualTo(CalibrationEffect.Verdict.ALEJA);
    assertThat(port.effects.get(0).difference()).isEqualByComparingTo("30");
  }

  @Test
  void aDifferenceInsideTheToleranceIsNoise() {
    build(new CalibrationEffectProperties(true, BigDecimal.valueOf(40)));

    run(List.of(caseOf("case-1", 60)));

    assertThat(port.effects.get(0).verdict()).isEqualTo(CalibrationEffect.Verdict.SIN_EFECTO);
  }

  @Test
  void theWithoutAnswerIsReusedByAnotherRunWithTheSameInputInsteadOfCallingTheProviderAgain() {
    var item = caseOf("case-1", 60);
    run(List.of(item));
    int firstWithout = promptsWithout.size();
    assertThat(firstWithout).isPositive();
    assertThat(port.baselines).hasSize(1);
    assertThat(reservedCalls()).isEqualTo(2 * (5 + 2));

    // Otra corrida del mismo curso con la misma entrada: la semilla distinta no cambia el hash.
    org.mockito.Mockito.clearInvocations(budget, publisher);
    promptsWith.clear();
    when(runs.loadExecution(runId)).thenReturn(execution("COURSE", List.of(item)));
    executor.execute(runId);

    assertThat(promptsWithout).hasSize(firstWithout);
    assertThat(promptsWith).isNotEmpty();
    assertThat(reservedCalls()).isEqualTo(5 + 2);
    assertThat(port.effects).hasSize(2);
    assertThat(port.effects.get(1).verdict()).isEqualTo(CalibrationEffect.Verdict.ACERCA);
    assertThat(port.effects.get(1).withoutPackage().distance())
        .isEqualByComparingTo(port.effects.get(0).withoutPackage().distance());
  }

  @Test
  void aChangedCaseIsNotReusedBecauseItsInputHashIsDifferent() {
    run(List.of(caseOf("case-1", 60)));
    int firstWithout = promptsWithout.size();
    org.mockito.Mockito.clearInvocations(budget);

    when(runs.loadExecution(runId)).thenReturn(execution("COURSE", List.of(caseOf("case-2", 60))));
    executor.execute(runId);

    assertThat(promptsWithout.size()).isGreaterThan(firstWithout);
    assertThat(port.baselines).hasSize(2);
    assertThat(reservedCalls()).isEqualTo(2 * (5 + 2));
  }

  @Test
  void theQuotaReservesTheWithoutRunAndTheLedgerSettlesWhatWasReallyUsed() {
    run(List.of(caseOf("case-1", 60)));

    // 1 caso × (5 de A + 1 de B + 1 del árbitro) de la corrida normal y otro tanto de la corrida sin paquete.
    assertThat(reservedCalls()).isEqualTo(2 * (5 + 1 + 1));
    var used = ArgumentCaptor.forClass(GatewayBudgetPort.Usage.class);
    verify(budget).consume(eq(reservation), used.capture());
    assertThat(used.getValue().calls()).isEqualTo(promptsWith.size() + promptsWithout.size());
    assertThat(promptsWithout).hasSameSizeAs(promptsWith);
  }

  @Test
  void switchingTheEffectOffRunsTheCalibrationAsBeforeWithoutExtraCalls() {
    build(new CalibrationEffectProperties(false, BigDecimal.valueOf(0.5)));

    run(List.of(caseOf("case-1", 60)));

    assertThat(promptsWithout).isEmpty();
    assertThat(port.effects).isEmpty();
    assertThat(port.baselines).isEmpty();
    assertThat(reservedCalls()).isEqualTo(5 + 1 + 1);
    verify(publisher).completeAndPublish(eq(runId), eq(courseId), any(), any());
  }

  @Test
  void anInstitutionalRunHasNoTeacherPackageSoItDoesNotMeasureAnEffect() {
    run("PLATFORM", List.of(caseOf("case-1", 60)));

    assertThat(promptsWithout).isEmpty();
    assertThat(port.effects).isEmpty();
  }

  @Test
  void ifTheWithoutRunFailsTheCalibrationStillClosesWithoutAnEffect() {
    withoutFails = true;

    run(List.of(caseOf("case-1", 60)));

    assertThat(promptsWithout).isNotEmpty();
    assertThat(port.effects).isEmpty();
    var metrics = ArgumentCaptor.forClass(CalibrationMetrics.Result.class);
    verify(publisher).completeAndPublish(eq(runId), eq(courseId), metrics.capture(), any());
    assertThat(metrics.getValue().passed()).isTrue();
    verify(publisher, never()).failAndPublish(any(), any(), any(), any());
  }

  @Test
  void whenTheStoreFailsToPlanTheCalibrationRunsWithoutTheEffect() {
    var broken = new MemoryPort() {
      @Override
      public Map<String, Baseline> findBaselines(UUID run, Collection<String> hashes) {
        throw new IllegalStateException("sin base");
      }
    };
    executor.setEffect(new CalibrationEffectMeasurer(broken, CalibrationEffectProperties.defaults(), JSON));

    run(List.of(caseOf("case-1", 60)));

    assertThat(promptsWithout).isEmpty();
    assertThat(reservedCalls()).isEqualTo(5 + 1 + 1);
    verify(publisher).completeAndPublish(eq(runId), eq(courseId), any(), any());
  }

  @Test
  void aModularRubricAlsoMeasuresItsEffectWithTheBasePrompt() {
    modular = true;
    when(runs.loadExecution(runId)).thenReturn(modularExecution(List.of(modularCaseOf("case-1", 60))));

    executor.execute(runId);

    assertThat(promptsWithout).isNotEmpty().allMatch(prompt -> !prompt.contains("Sé estricto")
        && prompt.contains("Rubrica modular"));
    assertThat(port.effects).hasSize(1);
    assertThat(port.effects.get(0).verdict()).isEqualTo(CalibrationEffect.Verdict.ACERCA);
    assertThat(port.effects.get(0).withoutPackage().distance()).isEqualByComparingTo("30");
    assertThat(port.baselines.values().iterator().next().scores()).containsOnlyKeys("Alpha", "Beta");
  }

  @Test
  void failingToStoreTheWithoutAnswerOnlyCostsTheReuse() {
    var failing = new MemoryPort() {
      @Override
      public void saveBaseline(UUID run, String hash, Baseline baseline) {
        throw new IllegalStateException("sin base");
      }
    };
    executor.setEffect(new CalibrationEffectMeasurer(failing, CalibrationEffectProperties.defaults(), JSON));

    run(List.of(caseOf("case-1", 60)));

    assertThat(failing.effects).hasSize(1);
    assertThat(failing.effects.get(0).verdict()).isEqualTo(CalibrationEffect.Verdict.ACERCA);
    verify(publisher).completeAndPublish(eq(runId), eq(courseId), any(), any());
  }
}
