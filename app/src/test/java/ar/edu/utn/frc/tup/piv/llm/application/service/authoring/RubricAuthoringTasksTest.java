package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AuthoringModelScope;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.MAPPER;
import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.drafts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricPreflightResult;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Tareas del modo A: validación previa corta y propuesta validada y coherente. */
class RubricAuthoringTasksTest {
  private static final String LEVELS = "{\"dimensions\":["
      + "{\"key\":\"autonomia\",\"levels\":{\"low\":{\"behavior\":\"b\",\"example\":\"e\",\"reference_score\":20},"
      + "\"medium\":{\"behavior\":\"m\",\"example\":\"e\",\"reference_score\":55},"
      + "\"high\":{\"behavior\":\"a\",\"example\":\"e\",\"reference_score\":90}}},"
      + "{\"key\":\"claridad\",\"levels\":{\"low\":{\"behavior\":\"b\",\"example\":\"e\",\"reference_score\":10},"
      + "\"medium\":{\"behavior\":\"m\",\"example\":\"e\",\"reference_score\":50},"
      + "\"high\":{\"behavior\":\"a\",\"example\":\"e\",\"reference_score\":80}}}]}";

  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final RubricAuthoringProperties properties = new RubricAuthoringProperties();
  private final RubricPreflightTask preflight = new RubricPreflightTask(model, MAPPER, properties);
  private final ProposedCaseScorer scorer = mock(ProposedCaseScorer.class);
  private final RubricBundleTask bundle = new RubricBundleTask(model, scorer, MAPPER);

  /** Sin evaluador disponible, cada caso queda con la nota del generador. */
  @BeforeEach
  void evaluatorUnavailable() {
    when(scorer.score(any(), any(), any(), any())).thenThrow(new ModelTimeoutException("sin evaluador"));
  }

  private void stubCases() {
    when(model.ask(contains("TAREA: NIVELES_RUBRICA_V1"), anyString())).thenReturn(reply(LEVELS));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW"))).thenReturn(reply(goldenCase(20, 15)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: MEDIUM")))
        .thenReturn(reply(goldenCase(50, 40)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: HIGH"))).thenReturn(reply(goldenCase(85, 75)));
  }

  private static Map<String, Integer> scores(int autonomia, int claridad) {
    return Map.of("autonomia", autonomia, "claridad", claridad);
  }

  private static String input(int cases) throws Exception {
    return MAPPER.writeValueAsString(new RubricAuthoringInput("Evaluá la autonomía", drafts(), cases));
  }

  private static ModelInvocationResult reply(String text) {
    return new ModelInvocationResult(text, "fake", "fake-model");
  }

  private static String goldenCase(int autonomia, int claridad) {
    return "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"no sé\"},{\"role\":\"TUTOR\",\"content\":\"¿qué"
        + " probaste?\"}],\"reference_scores\":{\"autonomia\":" + autonomia + ",\"claridad\":" + claridad + "},"
        + "\"score_justifications\":{\"autonomia\":\"x\",\"claridad\":\"y\"}}";
  }

  @Test
  void thePreflightAsksWithALowOutputCapAndKeepsTheFingerprint() throws Exception {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("{\"sufficient\":true,\"missing\":[]}"));

    var result = MAPPER.readValue(preflight.run(input(3)), RubricPreflightResult.class);

    assertThat(preflight.kind()).isEqualTo(AuthoringJobKind.RUBRIC_PREFLIGHT);
    assertThat(result.sufficient()).isTrue();
    assertThat(result.fingerprint()).hasSize(64);
    var user = ArgumentCaptor.forClass(String.class);
    verify(model).ask(contains("TAREA: VALIDACION_PREVIA_RUBRICA_V2"), user.capture(), eq(2048));
    assertThat(user.getValue()).contains("<prompt_docente>").contains("CLAVES: autonomia,claridad");
  }

  @Test
  void anInsufficientPreflightSaysWhatIsMissingPerDimension() throws Exception {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("{\"sufficient\":false,\"missing\":"
        + "[{\"dimension_key\":\"claridad\",\"reason\":\"No dice qué se observa\"}]}"));

    var result = MAPPER.readValue(preflight.run(input(3)), RubricPreflightResult.class);

    assertThat(result.sufficient()).isFalse();
    assertThat(result.missing()).containsExactly(new RubricPreflightResult.Missing("claridad", "No dice qué se observa"));
  }

  @Test
  void aBadPreflightReplyIsRetried() throws Exception {
    String in = input(3);
    for (String bad : List.of("{}", "{\"sufficient\":\"si\"}", "{\"sufficient\":false}",
        "{\"sufficient\":false,\"missing\":[{\"dimension_key\":\"otra\",\"reason\":\"r\"}]}",
        "{\"sufficient\":false,\"missing\":[{\"dimension_key\":\"claridad\",\"reason\":\" \"}]}",
        "{\"sufficient\":false,\"missing\":[{\"dimension_key\":\"claridad\",\"reason\":\"r\"},"
            + "{\"dimension_key\":\"claridad\",\"reason\":\"r\"}]}",
        "{\"sufficient\":false,\"missing\":[1]}")) {
      when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(bad));
      assertThatThrownBy(() -> preflight.run(in)).as(bad).isInstanceOf(InvalidAuthoringOutputException.class);
    }
  }

  @Test
  void theProposalBuildsLevelsThenOneCasePerLevel() throws Exception {
    when(model.ask(contains("TAREA: NIVELES_RUBRICA_V1"), anyString())).thenReturn(reply(LEVELS));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW"))).thenReturn(reply(goldenCase(20, 15)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: MEDIUM")))
        .thenReturn(reply(goldenCase(50, 40)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: HIGH"))).thenReturn(reply(goldenCase(85, 75)));

    JsonNode result = MAPPER.readTree(bundle.run(input(4)));

    assertThat(bundle.kind()).isEqualTo(AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL);
    assertThat(result.at("/dimensions/0/name").asText()).isEqualTo("Autonomía");
    assertThat(result.at("/dimensions/1/levels/high/reference_score").asInt()).isEqualTo(80);
    assertThat(result.get("golden_cases")).hasSize(4);
    assertThat(result.at("/golden_cases/3/level_hint").asText()).isEqualTo("LOW");
    assertThat(result.at("/provenance/origin").asText()).isEqualTo("AI_ASSISTED");
    assertThat(result.at("/provenance/generator_version").asText()).isEqualTo(RubricBundleTask.GENERATOR_VERSION);
    verify(model, times(4)).ask(contains("TAREA: CASO_RUBRICA_V2"), contains("<rubrica>"));
  }

  @Test
  void aCaseOutOfItsLevelOrABrokenShapeIsRetried() throws Exception {
    String in = input(3);
    when(model.ask(contains("TAREA: NIVELES_RUBRICA_V1"), anyString())).thenReturn(reply(LEVELS));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), anyString())).thenReturn(reply(goldenCase(95, 95)));
    assertThatThrownBy(() -> bundle.run(in)).isInstanceOf(InvalidAuthoringOutputException.class);

    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW"))).thenReturn(reply(goldenCase(20, 15)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: MEDIUM"))).thenReturn(reply(goldenCase(5, 40)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: HIGH"))).thenReturn(reply(goldenCase(85, 75)));
    assertThatThrownBy(() -> bundle.run(in)).isInstanceOf(InvalidAuthoringOutputException.class);

    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: MEDIUM"))).thenReturn(reply(goldenCase(50, 40)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: HIGH"))).thenReturn(reply(goldenCase(40, 75)));
    assertThatThrownBy(() -> bundle.run(in)).isInstanceOf(InvalidAuthoringOutputException.class);

    when(model.ask(contains("TAREA: NIVELES_RUBRICA_V1"), anyString())).thenReturn(reply("{\"otra\":1}"));
    assertThatThrownBy(() -> bundle.run(in)).isInstanceOf(InvalidAuthoringOutputException.class);
  }

  @Test
  void theEvaluatorSetsTheScoresTheCalibrationWillCompareAgainst() throws Exception {
    stubCases();
    org.mockito.Mockito.reset(scorer);
    when(scorer.score(any(), any(), any(), any())).thenReturn(scores(5, 3), scores(45, 30), scores(95, 90));

    JsonNode result = MAPPER.readTree(bundle.run(input(3)));

    assertThat(result.at("/golden_cases/0/reference_scores/autonomia").asInt()).isEqualTo(5);
    assertThat(result.at("/golden_cases/1/reference_scores/claridad").asInt()).isEqualTo(30);
    assertThat(result.at("/golden_cases/2/reference_scores/autonomia").asInt()).isEqualTo(95);
    assertThat(result.at("/golden_cases/0/score_justifications/autonomia").asText())
        .isEqualTo("Puntaje asignado por el evaluador del curso para el nivel LOW.");
    verify(model, times(3)).ask(contains("TAREA: CASO_RUBRICA_V2"), anyString());
  }

  @Test
  void aCaseTheEvaluatorPlacesOutOfItsLevelIsDraftedAgain() throws Exception {
    stubCases();
    org.mockito.Mockito.reset(scorer);
    when(scorer.score(any(), any(), any(), any()))
        .thenReturn(scores(60, 60), scores(10, 5), scores(45, 30), scores(95, 90));

    JsonNode result = MAPPER.readTree(bundle.run(input(3)));

    assertThat(result.at("/golden_cases/0/reference_scores/autonomia").asInt()).isEqualTo(10);
    verify(model, times(2)).ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW"));
  }

  @Test
  void whenTheEvaluatorNeverAgreesOrFailsTheGeneratorScoresStay() throws Exception {
    stubCases();
    org.mockito.Mockito.reset(scorer);
    when(scorer.score(any(), any(), any(), any()))
        .thenReturn(scores(60, 60), scores(60, 60), scores(60, 60))
        .thenThrow(new InvalidAuthoringOutputException("no"))
        .thenReturn(scores(95, 90));

    JsonNode result = MAPPER.readTree(bundle.run(input(3)));

    assertThat(result.at("/golden_cases/0/reference_scores/autonomia").asInt()).isEqualTo(20);
    assertThat(result.at("/golden_cases/1/reference_scores/autonomia").asInt()).isEqualTo(50);
    assertThat(result.at("/golden_cases/2/reference_scores/autonomia").asInt()).isEqualTo(95);
    verify(model, times(RubricBundleTask.CASE_ATTEMPTS)).ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW"));
  }

  @Test
  void aRedraftThatBreaksTheRulesKeepsTheFirstCase() throws Exception {
    stubCases();
    org.mockito.Mockito.reset(scorer);
    when(scorer.score(any(), any(), any(), any())).thenReturn(scores(60, 60), scores(45, 30), scores(95, 90));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW")))
        .thenReturn(reply(goldenCase(20, 15)), reply("{\"broken\":true}"));

    JsonNode result = MAPPER.readTree(bundle.run(input(3)));

    assertThat(result.at("/golden_cases/0/reference_scores/autonomia").asInt()).isEqualTo(20);
    assertThat(result.at("/golden_cases/1/reference_scores/autonomia").asInt()).isEqualTo(45);
  }

  @Test
  void aCaseWhoseGeneratorAutoScoresOutOfBandIsScoredByEvaluator() throws Exception {
    when(model.ask(contains("TAREA: NIVELES_RUBRICA_V1"), anyString())).thenReturn(reply(LEVELS));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW"))).thenReturn(reply(goldenCase(90, 90)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: MEDIUM"))).thenReturn(reply(goldenCase(50, 40)));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: HIGH"))).thenReturn(reply(goldenCase(85, 75)));

    org.mockito.Mockito.reset(scorer);
    when(scorer.score(any(), any(), any(), any())).thenReturn(scores(15, 10), scores(45, 30), scores(95, 90));

    JsonNode result = MAPPER.readTree(bundle.run(input(3)));

    assertThat(result.at("/golden_cases/0/reference_scores/autonomia").asInt()).isEqualTo(15);
    assertThat(result.at("/golden_cases/0/score_justifications/autonomia").asText())
        .isEqualTo("Puntaje asignado por el evaluador del curso para el nivel LOW.");
  }

  @Test
  void aRedraftWithOutOfBandGeneratorScoresIsStillScoredByEvaluator() throws Exception {
    stubCases();
    org.mockito.Mockito.reset(scorer);
    when(scorer.score(any(), any(), any(), any()))
        .thenReturn(scores(60, 60), scores(12, 8), scores(45, 30), scores(95, 90));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW")))
        .thenReturn(reply(goldenCase(20, 15)), reply(goldenCase(90, 90)));

    JsonNode result = MAPPER.readTree(bundle.run(input(3)));

    assertThat(result.at("/golden_cases/0/reference_scores/autonomia").asInt()).isEqualTo(12);
  }

  @Test
  void aRedraftBudgetExceededFallsBackToFirstCase() throws Exception {
    stubCases();
    org.mockito.Mockito.reset(scorer);
    when(scorer.score(any(), any(), any(), any())).thenReturn(scores(60, 60), scores(45, 30), scores(95, 90));
    when(model.ask(contains("TAREA: CASO_RUBRICA_V2"), contains("NIVEL: LOW")))
        .thenReturn(reply(goldenCase(20, 15)))
        .thenThrow(new BudgetExceededException(ModelFunction.GENERATOR, "Sin saldo"));

    JsonNode result = MAPPER.readTree(bundle.run(input(3)));

    assertThat(result.at("/golden_cases/0/reference_scores/autonomia").asInt()).isEqualTo(20);
  }

  @Test
  void aRequestStoredBeforeTheChoiceExistedReadsWithoutModelAndNeverWritesTheKey() throws Exception {
    String old = "{\"userPrompt\":\"Evaluá\",\"dimensions\":[{\"key\":\"autonomia\",\"name\":\"Autonomía\","
        + "\"weight\":100,\"description\":\"Razona antes de pedir\"}],\"caseCount\":3}";

    var read = MAPPER.readValue(old, RubricAuthoringInput.class);

    assertThat(read.deploymentId()).isNull();
    assertThat(MAPPER.writeValueAsString(read)).doesNotContain("deploymentId");
    UUID chosen = UUID.randomUUID();
    var stored = MAPPER.writeValueAsString(new RubricAuthoringInput("Evaluá", drafts(), 3, chosen));
    assertThat(MAPPER.readValue(stored, RubricAuthoringInput.class).deploymentId()).isEqualTo(chosen);
  }

  @Test
  void bothTasksAskTheChosenModelAndOnlyWhileGenerating() throws Exception {
    UUID chosen = UUID.randomUUID();
    var seen = new java.util.ArrayList<java.util.Optional<UUID>>();
    when(model.ask(anyString(), anyString(), anyInt())).thenAnswer(call -> {
      seen.add(AuthoringModelScope.current());
      return reply("{\"sufficient\":true,\"missing\":[]}");
    });
    when(model.ask(anyString(), anyString())).thenAnswer(call -> {
      seen.add(AuthoringModelScope.current());
      String system = call.getArgument(0);
      String user = call.getArgument(1);
      return reply(system.contains("NIVELES_RUBRICA_V1") ? LEVELS
          : user.contains("NIVEL: LOW") ? goldenCase(20, 15)
          : user.contains("NIVEL: MEDIUM") ? goldenCase(50, 40) : goldenCase(85, 75));
    });
    String in = MAPPER.writeValueAsString(new RubricAuthoringInput("Evaluá la autonomía", drafts(), 3, chosen));

    preflight.run(in);
    bundle.run(in);

    assertThat(seen).hasSize(5).allSatisfy(each -> assertThat(each).contains(chosen));
    assertThat(AuthoringModelScope.current()).isEmpty();
    seen.clear();
    preflight.run(input(3));
    assertThat(seen).containsExactly(java.util.Optional.empty());
  }
}
