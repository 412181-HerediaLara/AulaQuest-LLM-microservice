package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** La calibración de un curso certifica al equipo completo: A con la regla
 * escalonada y B y el árbitro con el mismo prompt team-1.0. */
class RealCalibrationExecutorTeamTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final List<String> KEYS = List.of("autonomy", "clarity", "progression", "compliance", "efficiency");
  private static final List<Integer> ANCHORS = List.of(25, 60, 90);

  private final UUID runId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private final UUID deploymentA = UUID.randomUUID();
  private final UUID deploymentB = UUID.randomUUID();
  private final UUID deploymentArbiter = UUID.randomUUID();
  private final CalibrationRunExecutionPort runs = mock(CalibrationRunExecutionPort.class);
  private final CalibrationCredentialPort credentials = mock(CalibrationCredentialPort.class);
  private final CalibrationResultPublisher publisher = mock(CalibrationResultPublisher.class);
  private final CalibrationTeamResolver resolver = mock(CalibrationTeamResolver.class);
  private final GatewayBudgetPort budget = mock(GatewayBudgetPort.class);
  private final List<String> promptsOfA = new CopyOnWriteArrayList<>();
  private final List<String> promptsOfB = new CopyOnWriteArrayList<>();
  private final List<String> promptsOfArbiter = new CopyOnWriteArrayList<>();
  private final AtomicInteger callsOfA = new AtomicInteger();
  private final UUID reservation = UUID.randomUUID();
  private Script script = new Script();
  private RealCalibrationExecutor executor;

  /** Qué contesta cada miembro según el marcador del caso que aparece en el prompt. */
  private static final class Script {
    final Map<String, String> a = new LinkedHashMap<>();
    final Map<String, String> b = new LinkedHashMap<>();
    final Map<String, String> arbiter = new LinkedHashMap<>();
    final java.util.Set<String> bDown = new java.util.HashSet<>();
    /** Casos en que B falla en la primera llamada y responde en la segunda. */
    final java.util.Set<String> bFlaky = new java.util.HashSet<>();
    /** El árbitro falla en la primera llamada y responde en la segunda. */
    boolean arbiterFlaky;
    /** El árbitro nunca responde. */
    boolean arbiterDown;
  }

  /** Lo que cada respuesta de B y del árbitro informó al cerrar su intento físico (VALID o INVALID). */
  private final List<Boolean> validationsOfB = new CopyOnWriteArrayList<>();
  private final List<Boolean> validationsOfArbiter = new CopyOnWriteArrayList<>();

  private final java.util.Set<String> failedOnce = java.util.concurrent.ConcurrentHashMap.newKeySet();

  private static String reading(String level, int score) {
    return level + ":" + score;
  }

  /** Respuesta team-1.0 de un evaluador; {@code overrides} pisa dimensiones sueltas ("nivel:nota"). */
  private static String team(String base, Map<String, String> overrides) {
    List<String> items = new ArrayList<>();
    for (String key : KEYS) {
      String[] parts = overrides.getOrDefault(key, base).split(":");
      items.add("{\"unitId\":\"" + key + "\",\"level\":\"" + parts[0] + "\",\"score\":" + parts[1]
          + ",\"citation\":{\"turn\":0,\"text\":\"cita de " + key + "\"}}");
    }
    return "{\"schemaVersion\":\"team-1.0\",\"dimensions\":[" + String.join(",", items) + "]}";
  }

  private static String arbiterChoosing(String side) {
    return "{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":[{\"dimension\":\"autonomy\",\"decision\":\"CHOSEN\","
        + "\"side\":\"" + side + "\",\"rule\":\"rubrica\",\"reason\":\"motivo de prueba\"}]}";
  }

  private static final String ARBITER_DOUBT =
      "{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":[{\"dimension\":\"autonomy\",\"decision\":\"DOUBT\","
          + "\"reason\":\"ninguna regla resuelve\"}]}";

  private static String markerOf(String prompt) {
    for (String marker : List.of("case-agree", "case-dispute", "case-doubt", "case-bdown", "case-old")) {
      if (prompt.contains(marker)) {
        return marker;
      }
    }
    throw new IllegalStateException("prompt sin marcador de caso");
  }

  private CalibrationProviderPort provider() {
    return new CalibrationProviderPort() {
      @Override
      public CalibrationProviderReply invoke(UUID deploymentId, CalibrationCredential credential,
          CalibrationProviderInvocation invocation) {
        String prompt = invocation.prompt();
        if (deploymentId.equals(deploymentA)) {
          callsOfA.incrementAndGet();
          promptsOfA.add(prompt);
          return reply(script.a.get(markerOf(prompt)), "fp-a");
        }
        if (deploymentId.equals(deploymentB)) {
          promptsOfB.add(prompt);
          if (script.bDown.contains(markerOf(prompt))
              || script.bFlaky.contains(markerOf(prompt)) && failedOnce.add("B:" + markerOf(prompt))) {
            throw new ProviderException("PROVIDER_DOWN", "caído", null,
                ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
          }
          return reply(script.b.get(markerOf(prompt)), "fp-b", validationsOfB);
        }
        promptsOfArbiter.add(prompt);
        if (script.arbiterDown || script.arbiterFlaky && failedOnce.add("ARBITER")) {
          throw new ProviderException("PROVIDER_DOWN", "caído", null,
              ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
        }
        // El árbitro responde lo mismo sin importar el prompt: cada test tiene un solo desacuerdo.
        return reply(script.arbiter.values().iterator().next(), "fp-arbiter", validationsOfArbiter);
      }

      @Override
      public CalibrationModelCapabilities capabilitiesFor(String providerKey, String modelId) {
        return new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, false),
            new CalibrationModelCapabilities.Features(false, false, true, true));
      }
    };
  }

  private static CalibrationProviderReply reply(String text, String fingerprint) {
    return new CalibrationProviderReply(text, 100, 50, fingerprint);
  }

  private static CalibrationProviderReply reply(String text, String fingerprint, List<Boolean> validations) {
    return new CalibrationProviderReply(text, 100, 50, fingerprint, validations::add);
  }

  private static CalibrationCredential credential(UUID id) {
    return new CalibrationCredential(new CalibrationCredential.Identity(id, "openai-compatible", "k"),
        new CalibrationCredential.Secrets(new byte[0], new byte[0], "***"),
        new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()));
  }

  private CalibrationTeam.Member member(UUID deployment, String model) {
    return new CalibrationTeam.Member(deployment, credential(UUID.randomUUID()), "openai-compatible", model, "v1",
        new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, false),
            new CalibrationModelCapabilities.Features(false, false, true, true)));
  }

  private static CalibrationCase caseOf(String marker, int human) {
    Map<Dimension, Integer> scores = new EnumMap<>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      scores.put(dimension, human);
    }
    return new CalibrationCase(UUID.randomUUID(),
        JSON.createArrayNode().add(JSON.createObjectNode().put("role", "STUDENT").put("content", marker)),
        JSON.createObjectNode().put("topic", "colas"), scores, Map.of());
  }

  private CalibrationRunExecution execution(List<CalibrationCase> cases) {
    return execution(cases, null);
  }

  private CalibrationRunExecution execution(List<CalibrationCase> cases, String teacherInstructions) {
    Map<Dimension, Integer> weights = new EnumMap<>(Dimension.class);
    Map<String, List<Integer>> anchors = new LinkedHashMap<>();
    for (Dimension dimension : Dimension.values()) {
      weights.put(dimension, 20);
      anchors.put(dimension.name(), ANCHORS);
    }
    return new CalibrationRunExecution(
        new CalibrationRunExecution.RunContext(new CalibrationRunExecution.CalibrationRun(runId, courseId, "COURSE"),
            new CalibrationRunExecution.CalibrationDeployment(deploymentA, UUID.randomUUID(), "openai-compatible",
                "deepseek")),
        new CalibrationRunExecution.Content("Rubrica de prueba", null, teacherInstructions, List.of(), cases),
        new CalibrationRunExecution.Scoring(weights, Map.of(), anchors),
        new CalibrationRunExecution.Inference(7L));
  }

  @BeforeEach
  void build() {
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
    executor = new RealCalibrationExecutor(runs, credentials, provider(),
        new CalibrationExecutorDependencies(JSON, policy, mock(CalibrationEvaluatorSkillsPort.class), budget,
            thresholds, properties),
        publisher, mock(CalibratedEvaluatorPromotion.class));
    executor.setTeamResolver(resolver);
  }

  private void completeTeam() {
    when(resolver.resolve(courseId)).thenReturn(
        new CalibrationTeam(member(deploymentB, "luna"), member(deploymentArbiter, "qwen")));
  }

  private void run(List<CalibrationCase> cases) {
    when(runs.loadExecution(runId)).thenReturn(execution(cases));
    executor.execute(runId);
  }

  private List<JsonNode> savedEvidence() throws Exception {
    var captor = ArgumentCaptor.forClass(String.class);
    verify(runs, org.mockito.Mockito.atLeast(0)).saveTeamEvidence(eq(runId), any(), captor.capture());
    List<JsonNode> all = new ArrayList<>();
    for (String text : captor.getAllValues()) {
      all.add(JSON.readTree(text));
    }
    return all;
  }

  private JsonNode outcome(JsonNode evidence, String dimension) {
    for (JsonNode node : evidence.path("outcomes")) {
      if (dimension.equals(node.path("dimension").asText())) {
        return node;
      }
    }
    throw new AssertionError("sin " + dimension);
  }

  @Test
  void aCaseWhereAAndBAgreeOnLevelIsResolvedByAWithoutCallingTheArbiter() throws Exception {
    completeTeam();
    script.a.put("case-agree", team("high:90", Map.of()));
    script.b.put("case-agree", team("high:85", Map.of()));

    run(List.of(caseOf("case-agree", 90)));

    assertThat(promptsOfArbiter).isEmpty();
    var evidence = savedEvidence().get(0);
    var autonomy = outcome(evidence, "AUTONOMY");
    assertThat(autonomy.path("resolution").asText()).isEqualTo("AGREED");
    assertThat(autonomy.path("score").asInt()).isEqualTo(90);
    assertThat(autonomy.path("a").path("level").asText()).isEqualTo("HIGH");
    assertThat(autonomy.path("b").path("score").asInt()).isEqualTo(85);
    assertThat(autonomy.path("a").path("citation").asText()).isEqualTo("cita de autonomy");
    assertThat(autonomy.path("referenceLevel").asText()).isEqualTo("HIGH");
    verify(runs, never()).recordVerdict(any(), any(), any());
  }

  @Test
  void eachCaseSavesTheHashOfWhatABAndTheArbiterReadAndTheTextOfTheABPrompt() throws Exception {
    completeTeam();
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("B"));
    CalibrationCase item = caseOf("case-dispute", 60);

    run(List.of(item));

    var saved = ArgumentCaptor.forClass(CalibrationRunExecutionPort.TeamPrompts.class);
    verify(runs).saveTeamPrompts(eq(runId), eq(item.id()), saved.capture(), eq(true));
    var prompts = saved.getValue();
    assertThat(promptsOfA).isNotEmpty().allMatch(prompts.abText()::equals);
    assertThat(promptsOfB).allMatch(prompts.abText()::equals);
    assertThat(prompts.abSha256()).isEqualTo(CalibrationTeamEvaluator.sha256(prompts.abText())).hasSize(64);
    assertThat(prompts.arbiterSha256()).isEqualTo(CalibrationTeamEvaluator.sha256(promptsOfArbiter.get(0)));
  }

  @Test
  void theArbiterReadsTheSameContextAndConversationAsAAndBAndTheSavedPromptIsTheOneItRead() throws Exception {
    completeTeam();
    when(runs.loadEffectiveProfile(runId)).thenReturn(Optional.of(new CalibrationRunExecution.EffectiveProfile(
        "profile-hash", "{\"profile\":{\"skills\":[{\"skillKey\":\"pautas\",\"contentMarkdown\":"
            + "\"D1. Contar qué hace cuenta como contexto.\"}]}}")));
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("B"));
    CalibrationCase item = caseOf("case-dispute", 60);
    when(runs.loadExecution(runId)).thenReturn(
        execution(List.of(item), "INSTRUCCIONES-DEL-DOCENTE: pedí siempre un ejemplo"));

    executor.execute(runId);

    assertThat(promptsOfArbiter).hasSize(1);
    String arbiter = promptsOfArbiter.get(0);
    String ab = promptsOfA.get(0);
    // Lo que sostiene la medición: el árbitro ve la conversación, la rúbrica, los rangos, las instrucciones y las pautas.
    assertThat(arbiter).contains("case-dispute").contains("Rubrica de prueba")
        .contains("RANGOS DE PUNTAJE POR NIVEL").contains("INSTRUCCIONES-DEL-DOCENTE: pedí siempre un ejemplo")
        .contains("- [D1] Contar qué hace cuenta como contexto.").contains("PAUTAS DEL DOCENTE")
        .contains("cita de autonomy").contains("DIMENSIONES EN DESACUERDO");
    // Y lo ve igual que A y B: el tramo del contexto base es el mismo texto.
    String abContext = ab.substring(ab.indexOf("Rubrica de prueba"), ab.indexOf("Respondé únicamente"));
    assertThat(arbiter).contains(abContext);
    var saved = ArgumentCaptor.forClass(CalibrationRunExecutionPort.TeamPrompts.class);
    verify(runs).saveTeamPrompts(eq(runId), eq(item.id()), saved.capture(), eq(true));
    assertThat(saved.getValue().arbiterText()).isEqualTo(arbiter);
    assertThat(saved.getValue().arbiterSha256()).isEqualTo(CalibrationTeamEvaluator.sha256(arbiter));
  }

  @Test
  void aCaseResolvedWithoutTheArbiterSavesNoArbiterHash() throws Exception {
    completeTeam();
    script.a.put("case-agree", team("high:90", Map.of()));
    script.b.put("case-agree", team("high:85", Map.of()));

    run(List.of(caseOf("case-agree", 90)));

    var saved = ArgumentCaptor.forClass(CalibrationRunExecutionPort.TeamPrompts.class);
    verify(runs).saveTeamPrompts(eq(runId), any(), saved.capture(), eq(true));
    assertThat(saved.getValue().arbiterSha256()).isNull();
    assertThat(saved.getValue().arbiterText()).isNull();
    assertThat(promptsOfArbiter).isEmpty();
  }

  @Test
  void aDisagreementIsDecidedByTheArbiterAndTheChosenSideScoresAgainstTheReference() throws Exception {
    completeTeam();
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("B"));

    run(List.of(caseOf("case-dispute", 60)));

    assertThat(promptsOfArbiter).hasSize(1);
    var autonomy = outcome(savedEvidence().get(0), "AUTONOMY");
    assertThat(autonomy.path("resolution").asText()).isEqualTo("ARBITER_B");
    assertThat(autonomy.path("score").asInt()).isEqualTo(60);
    assertThat(autonomy.path("arbiter").path("rule").asText()).isEqualTo("rubrica");
    assertThat(autonomy.path("referenceLevel").asText()).isEqualTo("MEDIUM");
    var model = ArgumentCaptor.forClass(Map.class);
    verify(runs).saveCase(eq(runId), any(), model.capture(), any(), any());
    assertThat(model.getValue().get(Dimension.AUTONOMY)).isEqualTo(60);
    verify(runs, never()).recordVerdict(any(), any(), any());
  }

  @Test
  void theTeacherRulesOfTheFrozenSnapshotReachABAndTheArbiterOfTheCalibration() throws Exception {
    var rules = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.class);
    var rule = new ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule(
        UUID.randomUUID(), "autonomy", "Si pide la solución completa, no sube de nivel.");
    when(rules.frozenRulesFor(runId, courseId)).thenReturn(List.of(rule));
    executor.setTeacherRules(rules);
    completeTeam();
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("B"));

    run(List.of(caseOf("case-dispute", 60)));

    String citable = "[docente:" + rule.id() + "]";
    assertThat(promptsOfA).allSatisfy(prompt -> assertThat(prompt).contains("REGLAS DEL DOCENTE").contains(citable));
    assertThat(promptsOfB).allSatisfy(prompt -> assertThat(prompt).contains("REGLAS DEL DOCENTE").contains(citable));
    assertThat(promptsOfArbiter).hasSize(1);
    assertThat(promptsOfArbiter.get(0)).contains("docente:" + rule.id());
  }

  @Test
  void withoutRulesInTheSnapshotThePromptsOfTheCalibrationDoNotChange() throws Exception {
    var rules = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.class);
    when(rules.frozenRulesFor(runId, courseId)).thenReturn(List.of());
    executor.setTeacherRules(rules);
    completeTeam();
    script.a.put("case-agree", team("high:90", Map.of()));
    script.b.put("case-agree", team("high:85", Map.of()));

    run(List.of(caseOf("case-agree", 90)));

    assertThat(promptsOfA).allSatisfy(prompt -> assertThat(prompt).doesNotContain("REGLAS DEL DOCENTE"));
    assertThat(promptsOfB).allSatisfy(prompt -> assertThat(prompt).doesNotContain("REGLAS DEL DOCENTE"));
  }

  @Test
  void aCaseInDoubtCountsAsDoubtAndNotAsAHitAndTheTeamIsRecordedWithTheRun() throws Exception {
    completeTeam();
    script.a.put("case-agree", team("high:90", Map.of()));
    script.b.put("case-agree", team("high:90", Map.of()));
    script.a.put("case-doubt", team("low:25", Map.of("autonomy", "high:90")));
    script.b.put("case-doubt", team("low:25", Map.of()));
    script.arbiter.put("case-doubt", ARBITER_DOUBT);

    run(List.of(caseOf("case-agree", 90), caseOf("case-doubt", 25)));

    var evidence = savedEvidence();
    var doubtful = evidence.stream().map(node -> outcome(node, "AUTONOMY"))
        .filter(node -> "DOUBT".equals(node.path("resolution").asText())).findFirst().orElseThrow();
    assertThat(doubtful.path("score").isNull() || doubtful.path("score").isMissingNode()).isTrue();
    assertThat(doubtful.path("arbiter").path("reason").asText()).isEqualTo("ninguna regla resuelve");
    // 5 notas acertadas de 10: el caso en duda no es un acierto, así que la calibración no aprueba.
    var verdict = ArgumentCaptor.forClass(String.class);
    verify(runs).recordVerdict(eq(runId), eq(CalibrationVerdict.CODE), verdict.capture());
    assertThat(verdict.getValue()).contains("1 caso en duda").contains("50 %");
    var metrics = ArgumentCaptor.forClass(CalibrationMetrics.Result.class);
    verify(publisher).completeAndPublish(eq(runId), eq(courseId), metrics.capture(), any());
    assertThat(metrics.getValue().passed()).isFalse();
    assertThat(metrics.getValue().levels().doubtfulCases()).isEqualTo(1);
    // La política de la corrida deja dicho qué miembros certificó.
    var policy = ArgumentCaptor.forClass(String.class);
    verify(runs).recordInference(eq(runId), policy.capture(), anyString());
    JsonNode team = JSON.readTree(policy.getValue()).path("team");
    assertThat(team.path("complete").asBoolean()).isTrue();
    assertThat(team.path("doubtfulCases").asInt()).isEqualTo(1);
    assertThat(team.path("members").path("b").path("model").asText()).isEqualTo("luna");
    assertThat(team.path("members").path("b").path("deploymentId").asText()).isEqualTo(deploymentB.toString());
    assertThat(team.path("members").path("b").path("providerFingerprint").asText()).isEqualTo("fp-b");
    assertThat(team.path("members").path("arbiter").path("model").asText()).isEqualTo("qwen");
    assertThat(team.path("members").path("arbiter").path("providerFingerprint").asText()).isEqualTo("fp-arbiter");
  }

  @Test
  void aAndBReceiveTheSameTeamPromptWithTheSameRubric() {
    completeTeam();
    script.a.put("case-agree", team("high:90", Map.of()));
    script.b.put("case-agree", team("high:90", Map.of()));

    run(List.of(caseOf("case-agree", 90)));

    assertThat(promptsOfB).hasSize(1);
    assertThat(promptsOfA).allMatch(prompt -> prompt.equals(promptsOfB.get(0)));
    assertThat(promptsOfB.get(0)).contains("team-1.0").contains("Rubrica de prueba").contains("citation");
  }

  @Test
  void whenBDoesNotAnswerTheCaseIsADoubtInsteadOfBeingCertifiedByAAlone() throws Exception {
    completeTeam();
    script.a.put("case-bdown", team("high:90", Map.of()));
    script.bDown.add("case-bdown");

    run(List.of(caseOf("case-bdown", 90)));

    var autonomy = outcome(savedEvidence().get(0), "AUTONOMY");
    assertThat(autonomy.path("resolution").asText()).isEqualTo("DOUBT");
    assertThat(autonomy.path("arbiter").path("reason").asText()).isEqualTo(CalibrationTeamEvaluator.B_UNAVAILABLE);
    assertThat(promptsOfArbiter).isEmpty();
  }

  @Test
  void aBThatFailsOnceIsRetriedOnceAndTheCaseIsNotADoubt() throws Exception {
    completeTeam();
    script.a.put("case-agree", team("high:90", Map.of()));
    script.b.put("case-agree", team("high:85", Map.of()));
    script.bFlaky.add("case-agree");

    run(List.of(caseOf("case-agree", 90)));

    assertThat(promptsOfB).hasSize(2);
    assertThat(outcome(savedEvidence().get(0), "AUTONOMY").path("resolution").asText()).isEqualTo("AGREED");
  }

  @Test
  void anArbiterThatFailsOnceIsRetriedOnceAndStillDecides() throws Exception {
    completeTeam();
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("B"));
    script.arbiterFlaky = true;

    run(List.of(caseOf("case-dispute", 60)));

    assertThat(promptsOfArbiter).hasSize(2);
    assertThat(outcome(savedEvidence().get(0), "AUTONOMY").path("resolution").asText()).isEqualTo("ARBITER_B");
  }

  @Test
  void anArbiterThatNeverAnswersLeavesTheDisagreementInDoubtAfterTheRetry() throws Exception {
    completeTeam();
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("B"));
    script.arbiterDown = true;

    run(List.of(caseOf("case-dispute", 60)));

    assertThat(promptsOfArbiter).hasSize(2);
    assertThat(outcome(savedEvidence().get(0), "AUTONOMY").path("resolution").asText()).isEqualTo("DOUBT");
  }

  @Test
  void validRepliesOfBAndTheArbiterCloseTheirPhysicalAttemptAsValid() throws Exception {
    completeTeam();
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("B"));

    run(List.of(caseOf("case-dispute", 60)));

    assertThat(validationsOfB).containsExactly(true);
    assertThat(validationsOfArbiter).containsExactly(true);
    assertThat(outcome(savedEvidence().get(0), "AUTONOMY").path("resolution").asText()).isEqualTo("ARBITER_B");
  }

  @Test
  void aBWithAnInvalidFormatClosesEachAttemptAsInvalidIsRetriedAndLeavesTheCaseInDoubt() throws Exception {
    completeTeam();
    script.a.put("case-agree", team("high:90", Map.of()));
    script.b.put("case-agree", "no soy json");

    run(List.of(caseOf("case-agree", 90)));

    assertThat(promptsOfB).hasSize(2);
    assertThat(validationsOfB).containsExactly(false, false);
    var autonomy = outcome(savedEvidence().get(0), "AUTONOMY");
    assertThat(autonomy.path("resolution").asText()).isEqualTo("DOUBT");
    assertThat(autonomy.path("arbiter").path("reason").asText()).isEqualTo(CalibrationTeamEvaluator.B_UNAVAILABLE);
  }

  @Test
  void anArbiterWithAnInvalidFormatClosesEachAttemptAsInvalidIsRetriedAndLeavesTheDisagreementInDoubt()
      throws Exception {
    completeTeam();
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", "no soy json");

    run(List.of(caseOf("case-dispute", 60)));

    assertThat(promptsOfArbiter).hasSize(2);
    assertThat(validationsOfArbiter).containsExactly(false, false);
    assertThat(outcome(savedEvidence().get(0), "AUTONOMY").path("resolution").asText()).isEqualTo("DOUBT");
  }

  @Test
  void theTeamCallsOfTheCalibrationUseTheSeedsOfTheEvaluationRetries() {
    assertThat(ar.edu.utn.frc.tup.piv.llm.application.TeamCallSettings.ARBITER_FIRST_CALL)
        .isEqualTo(ar.edu.utn.frc.tup.piv.llm.application.TeamCallSettings.B_ATTEMPTS);
  }

  @Test
  void theQuotaReservesAWorstCaseWithBAndTheArbiterAndSettlesWhatWasReallyUsed() {
    completeTeam();
    script.a.put("case-agree", team("high:90", Map.of()));
    script.b.put("case-agree", team("high:90", Map.of()));
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("A"));

    run(List.of(caseOf("case-agree", 90), caseOf("case-dispute", 60)));

    var request = ArgumentCaptor.forClass(GatewayBudgetPort.ReservationRequest.class);
    verify(budget).reserve(request.capture());
    // 2 casos × (5 de A + 1 de B + 1 del árbitro).
    assertThat(request.getValue().calls()).isEqualTo(2 * (5 + 1 + 1));
    var used = ArgumentCaptor.forClass(GatewayBudgetPort.Usage.class);
    verify(budget).consume(eq(reservation), used.capture());
    // 2 de A por caso, 1 de B por caso y 1 del árbitro en el caso con desacuerdo.
    assertThat(used.getValue().calls()).isEqualTo(2 * 2 + 2 + 1);
    assertThat(used.getValue().tokens()).isEqualTo(7L * 150);
  }

  @Test
  void withoutBOrTheArbiterTheCalibrationRunsWithAAloneAndSaysTheTeamIsIncomplete() throws Exception {
    when(resolver.resolve(courseId)).thenReturn(new CalibrationTeam(null, member(deploymentArbiter, "qwen")));
    script.a.put("case-old", "{\"schemaVersion\":\"1.0\",\"scores\":["
        + String.join(",", KEYS.stream().map(key -> "{\"unitId\":\"" + key + "\",\"score\":90}").toList()) + "]}");

    run(List.of(caseOf("case-old", 90)));

    assertThat(promptsOfB).isEmpty();
    assertThat(promptsOfArbiter).isEmpty();
    assertThat(promptsOfA.get(0)).doesNotContain("team-1.0");
    verify(runs, never()).saveTeamEvidence(any(), any(), any());
    var request = ArgumentCaptor.forClass(GatewayBudgetPort.ReservationRequest.class);
    verify(budget).reserve(request.capture());
    assertThat(request.getValue().calls()).isEqualTo(5);
    var policy = ArgumentCaptor.forClass(String.class);
    verify(runs).recordInference(eq(runId), policy.capture(), anyString());
    JsonNode team = JSON.readTree(policy.getValue()).path("team");
    assertThat(team.path("complete").asBoolean()).isFalse();
    assertThat(team.path("missing").get(0).asText()).isEqualTo("EVALUATOR_B");
    assertThat(team.path("members").isMissingNode()).isTrue();
    verify(publisher).completeAndPublish(eq(runId), eq(courseId), any(), any());
  }

  @Test
  void aDerivedRunGivesTheArbiterOfTheCasesItReevaluatesTheSameContextAndLeavesTheReusedOnesUntouched()
      throws Exception {
    completeTeam();
    when(runs.loadEffectiveProfile(runId)).thenReturn(Optional.of(new CalibrationRunExecution.EffectiveProfile(
        "profile-hash", "{\"profile\":{\"skills\":[{\"skillKey\":\"pautas\",\"contentMarkdown\":"
            + "\"D1. Pauta marca-unica-derivada.\"}]}}")));
    var reused = caseOf("case-agree", 90);
    var fresh = caseOf("case-dispute", 60);
    Map<String, Integer> median = new LinkedHashMap<>();
    for (Dimension dimension : Dimension.values()) {
      median.put(dimension.name(), 90);
    }
    when(runs.loadReusedCases(runId)).thenReturn(Map.of(reused.id(),
        new CalibrationRunExecutionPort.ReusedCase(median, List.of(median), "{\"outcomes\":[]}")));
    script.a.put("case-dispute", team("medium:60", Map.of("autonomy", "high:90")));
    script.b.put("case-dispute", team("medium:60", Map.of()));
    script.arbiter.put("case-dispute", arbiterChoosing("B"));
    when(runs.loadExecution(runId)).thenReturn(execution(List.of(reused, fresh), "INSTRUCCIONES-DERIVADA-UNICAS"));

    executor.execute(runId);

    // Solo el caso que se reevalúa llega al árbitro, y llega con la conversación, las instrucciones y las pautas.
    assertThat(promptsOfArbiter).hasSize(1);
    assertThat(promptsOfArbiter.get(0)).contains("case-dispute").contains("INSTRUCCIONES-DERIVADA-UNICAS")
        .contains("- [D1] Pauta marca-unica-derivada.").contains("Rubrica de prueba").doesNotContain("case-agree");
    verify(runs, never()).saveTeamPrompts(eq(runId), eq(reused.id()), any(), org.mockito.ArgumentMatchers.anyBoolean());
    var saved = ArgumentCaptor.forClass(CalibrationRunExecutionPort.TeamPrompts.class);
    verify(runs).saveTeamPrompts(eq(runId), eq(fresh.id()), saved.capture(), org.mockito.ArgumentMatchers.anyBoolean());
    assertThat(saved.getValue().arbiterText()).isEqualTo(promptsOfArbiter.get(0));
  }

  @Test
  void aReusedCaseKeepsTheTeamReadingOfTheOriginalAndIsNotReserved() throws Exception {
    completeTeam();
    var reused = caseOf("case-agree", 90);
    var fresh = caseOf("case-dispute", 60);
    String stored = "{\"outcomes\":[{\"dimension\":\"AUTONOMY\",\"resolution\":\"DOUBT\",\"level\":null,"
        + "\"score\":null,\"a\":{\"level\":\"HIGH\",\"score\":90,\"turn\":0,\"citation\":\"x\"},\"b\":null,"
        + "\"arbiter\":{\"decision\":\"DOUBT\",\"side\":null,\"rule\":null,\"reason\":\"antes\"},"
        + "\"referenceLevel\":\"HIGH\"}]}";
    Map<String, Integer> median = new LinkedHashMap<>();
    for (Dimension dimension : Dimension.values()) {
      median.put(dimension.name(), 90);
    }
    when(runs.loadReusedCases(runId)).thenReturn(
        Map.of(reused.id(), new CalibrationRunExecutionPort.ReusedCase(median, List.of(median), stored)));
    script.a.put("case-dispute", team("medium:60", Map.of()));
    script.b.put("case-dispute", team("medium:60", Map.of()));

    run(List.of(reused, fresh));

    var request = ArgumentCaptor.forClass(GatewayBudgetPort.ReservationRequest.class);
    verify(budget).reserve(request.capture());
    assertThat(request.getValue().calls()).isEqualTo(5 + 1 + 1);
    assertThat(savedEvidence()).hasSize(2);
    var metrics = ArgumentCaptor.forClass(CalibrationMetrics.Result.class);
    verify(publisher).completeAndPublish(eq(runId), eq(courseId), metrics.capture(), any());
    assertThat(metrics.getValue().levels().doubtfulCases()).isEqualTo(1);
  }
}
