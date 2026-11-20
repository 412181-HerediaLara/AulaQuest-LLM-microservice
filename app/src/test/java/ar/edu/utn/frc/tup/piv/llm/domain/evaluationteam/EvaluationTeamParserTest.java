package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** El formato de A y B: nivel, puntaje y cita del turno del alumno, validado por esquema. */
class EvaluationTeamParserTest {
  private static final List<String> KEYS = List.of("autonomy", "clarity");

  private static String entry(String key, String level, String score, String citation) {
    return "{\"unitId\":\"" + key + "\",\"level\":" + level + ",\"score\":" + score
        + (citation == null ? "" : ",\"citation\":" + citation) + "}";
  }

  private static String json(String... entries) {
    return "{\"schemaVersion\":\"team-1.0\",\"dimensions\":[" + String.join(",", entries) + "]}";
  }

  private static final String CITE = "{\"turn\":2,\"text\":\"probé con un for y no entiendo el índice\"}";

  @Test
  void readsLevelScoreAndCitationPerDimensionInRubricOrder() {
    var evaluation = EvaluationTeamParser.parse(
        json(entry("clarity", "\"Medium\"", "55", CITE), entry("autonomy", "\"high\"", "88", CITE)), KEYS, 5);

    assertThat(evaluation.dimensions()).containsExactly("autonomy", "clarity");
    var autonomy = evaluation.verdicts().get("autonomy");
    assertThat(autonomy.level()).isEqualTo(EvaluationLevel.HIGH);
    assertThat(autonomy.score()).isEqualTo(88);
    assertThat(autonomy.citation().turnIndex()).isEqualTo(2);
    assertThat(autonomy.citation().text()).contains("for");
    assertThat(evaluation.verdicts().get("clarity").level()).isEqualTo(EvaluationLevel.MEDIUM);
  }

  private static String withRules(String key, String extra) {
    return "{\"unitId\":\"" + key + "\",\"level\":\"medium\",\"score\":55,\"citation\":" + CITE + extra + "}";
  }

  @Test
  void theOldFormatWithoutRulesOrJustificationStillParses() {
    var evaluation = EvaluationTeamParser.parse(
        json(entry("autonomy", "\"high\"", "88", CITE), entry("clarity", "\"low\"", "10", CITE)), KEYS, 5,
        java.util.Map.of(), List.of("P1"));

    var verdict = evaluation.verdicts().get("autonomy");
    assertThat(verdict.rules()).isEmpty();
    assertThat(verdict.discardedRules()).isEmpty();
    assertThat(verdict.justification()).isEmpty();
  }

  @Test
  void citedRulesAreValidatedAgainstTheRunAndUnknownOnesAreDiscardedAndRecorded() {
    var evaluation = EvaluationTeamParser.parse(json(
        withRules("autonomy", ",\"rules\":[\"P1\",\"a4\",\"P1\",\"docente:7\",\"X1\",\"\",5],"
            + "\"justification\":\"  cumple el ancla  \""),
        withRules("clarity", ",\"rules\":\"P1\"")), KEYS, 5, java.util.Map.of(),
        List.of("P1", "A4", "docente:7"));

    var autonomy = evaluation.verdicts().get("autonomy");
    assertThat(autonomy.rules()).containsExactly("P1", "A4", "docente:7");
    assertThat(autonomy.discardedRules()).containsExactly("X1");
    assertThat(autonomy.justification()).isEqualTo("cumple el ancla");
    assertThat(evaluation.verdicts().get("clarity").rules()).isEmpty();
  }

  @Test
  void withoutRuleIdsToCheckAgainstEveryCitedIdIsKept() {
    var evaluation = EvaluationTeamParser.parse(json(withRules("autonomy", ",\"rules\":[\"Q7\"]"),
        withRules("clarity", "")), KEYS, 5);

    assertThat(evaluation.verdicts().get("autonomy").rules()).containsExactly("Q7");
  }

  @Test
  void aLongJustificationIsCutAndRulesSurviveTheScoreCorrection() {
    var bands = java.util.Map.of("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow());
    var evaluation = EvaluationTeamParser.parse(json(
        withRules("autonomy", ",\"rules\":[\"A1\"],\"justification\":\"" + "y".repeat(500) + "\""),
        withRules("clarity", "")), KEYS, 5, bands, List.of("A1"));

    var verdict = evaluation.verdicts().get("autonomy");
    assertThat(verdict.justification()).hasSize(DimensionVerdict.MAX_JUSTIFICATION);
    assertThat(verdict.score()).isEqualTo(55);
    var corrected = EvaluationTeamParser.parse(json(
        "{\"unitId\":\"autonomy\",\"level\":\"low\",\"score\":80,\"citation\":" + CITE
            + ",\"rules\":[\"A1\"],\"justification\":\"j\"}", withRules("clarity", "")), KEYS, 5, bands,
        List.of("A1")).verdicts().get("autonomy");
    assertThat(corrected.score()).isEqualTo(40);
    assertThat(corrected.rules()).containsExactly("A1");
    assertThat(corrected.justification()).isEqualTo("j");
  }

  @Test
  void memberReadingsAndArbiterReadingsCarryRulesAndReadOldStoredOnes() throws Exception {
    var verdict = new DimensionVerdict("autonomy", EvaluationLevel.HIGH, 80, new TurnCitation(1, "x"),
        List.of("P1"), List.of("Z9"), "j");
    var reading = MemberReading.of(verdict);
    assertThat(reading.rules()).containsExactly("P1");
    assertThat(reading.discardedRules()).containsExactly("Z9");
    assertThat(reading.justification()).isEqualTo("j");
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var old = mapper.readValue("{\"level\":\"HIGH\",\"score\":80,\"turn\":1,\"citation\":\"x\"}",
        MemberReading.class);
    assertThat(old.rules()).isEmpty();
    assertThat(old.justification()).isEmpty();
    assertThat(mapper.readValue(mapper.writeValueAsString(reading), MemberReading.class)).isEqualTo(reading);

    var chosen = ArbiterResponseParser.parse("{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"a\",\"decision\":\"CHOSEN\",\"side\":\"A\",\"rule\":\"P1\","
        + "\"reason\":\"porque sí\"}]}").get("a");
    var arbiter = ArbiterReading.of(chosen);
    assertThat(arbiter.justification()).isEqualTo("porque sí");
    assertThat(arbiter.reason()).isEqualTo("porque sí");
    assertThat(ArbiterReading.of(new ArbiterDecision.Doubt("duda")).justification()).isEmpty();
    assertThat(new ArbiterDecision.Chosen(ArbiterSide.A, "P1").justification()).isEmpty();
  }

  @Test
  void aLevelWithoutCitationIsNotValid() {
    assertThatThrownBy(() -> EvaluationTeamParser.parse(
        json(entry("autonomy", "\"high\"", "88", CITE), entry("clarity", "\"low\"", "20", null)), KEYS, 5))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("Sin cita no hay nivel")
        .hasMessageContaining("clarity");
  }

  @Test
  void aCitationWithoutTextOrTurnIsNotValid() {
    assertThatThrownBy(() -> EvaluationTeamParser.parse(
        json(entry("autonomy", "\"high\"", "88", "{\"turn\":1,\"text\":\"  \"}"),
            entry("clarity", "\"low\"", "20", CITE)), KEYS, 5))
        .isInstanceOf(InvalidModelResponseException.class).hasMessageContaining("no trae texto");
    assertThatThrownBy(() -> EvaluationTeamParser.parse(
        json(entry("autonomy", "\"high\"", "88", "{\"text\":\"algo\"}"),
            entry("clarity", "\"low\"", "20", CITE)), KEYS, 5))
        .isInstanceOf(InvalidModelResponseException.class).hasMessageContaining("índice de turno");
  }

  @Test
  void aCitationPointingBeyondTheTranscriptIsNotValidButTheRangeIsOptional() {
    String doc = json(entry("autonomy", "\"high\"", "88", "{\"turn\":9,\"text\":\"x\"}"),
        entry("clarity", "\"low\"", "20", CITE));

    assertThatThrownBy(() -> EvaluationTeamParser.parse(doc, KEYS, 5))
        .isInstanceOf(InvalidModelResponseException.class).hasMessageContaining("tiene 5");
    assertThat(EvaluationTeamParser.parse(doc, KEYS, -1).dimensions()).hasSize(2);
  }

  @Test
  void aLongCitationIsCutToAnExcerpt() {
    String long400 = "a".repeat(400);
    var evaluation = EvaluationTeamParser.parse(
        json(entry("autonomy", "\"high\"", "88", "{\"turn\":0,\"text\":\"" + long400 + "\"}"),
            entry("clarity", "\"low\"", "20", CITE)), KEYS, 5);

    assertThat(evaluation.verdicts().get("autonomy").citation().text()).hasSize(TurnCitation.MAX_TEXT_LENGTH);
  }

  @Test
  void rejectsInvalidLevelScoreAndDimensions() {
    assertThatThrownBy(() -> EvaluationTeamParser.parse(
        json(entry("autonomy", "\"great\"", "88", CITE), entry("clarity", "\"low\"", "20", CITE)), KEYS, 5))
        .hasMessageContaining("low, medium o high");
    assertThatThrownBy(() -> EvaluationTeamParser.parse(
        json(entry("autonomy", "\"high\"", "188", CITE), entry("clarity", "\"low\"", "20", CITE)), KEYS, 5))
        .hasMessageContaining("entre 0 y 100");
    assertThatThrownBy(() -> EvaluationTeamParser.parse(
        json(entry("autonomy", "\"high\"", "88", CITE), entry("other", "\"low\"", "20", CITE)), KEYS, 5))
        .hasMessageContaining("fuera de la rúbrica");
    assertThatThrownBy(() -> EvaluationTeamParser.parse(json(entry("autonomy", "\"high\"", "88", CITE)), KEYS, 5))
        .hasMessageContaining("Falta la dimensión clarity");
    assertThatThrownBy(() -> EvaluationTeamParser.parse(
        json(entry("autonomy", "\"high\"", "88", CITE), entry("autonomy", "\"low\"", "20", CITE),
            entry("clarity", "\"low\"", "20", CITE)), KEYS, 5))
        .hasMessageContaining("repetida");
  }

  @Test
  void rejectsMalformedEnvelopes() {
    assertThatThrownBy(() -> EvaluationTeamParser.parse("no json", KEYS, 5))
        .isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> EvaluationTeamParser.parse("[]", KEYS, 5)).hasMessageContaining("objeto JSON");
    assertThatThrownBy(() -> EvaluationTeamParser.parse(" ", KEYS, 5)).hasMessageContaining("vacía");
    assertThatThrownBy(() -> EvaluationTeamParser.parse("{\"dimensions\":[]}", KEYS, 5))
        .hasMessageContaining("schemaVersion");
    assertThatThrownBy(() -> EvaluationTeamParser.parse("{\"schemaVersion\":\"team-1.0\"}", KEYS, 5))
        .hasMessageContaining("dimensions");
    assertThatThrownBy(() -> EvaluationTeamParser.parse(json("5"), KEYS, 5)).hasMessageContaining("objeto");
  }

  @Test
  void domainValuesEnforceTheirInvariants() {
    assertThatThrownBy(() -> new DimensionVerdict("a", EvaluationLevel.LOW, 10, null))
        .hasMessageContaining("Sin cita");
    assertThatThrownBy(() -> new TurnCitation(-1, "x")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TurnCitation(1, " ")).isInstanceOf(IllegalArgumentException.class);
    assertThat(EvaluationLevel.parse(null)).isEmpty();
    assertThat(EvaluationLevel.LOW.wire()).isEqualTo("low");
    var citation = new TurnCitation(0, "x");
    assertThatThrownBy(() -> new DimensionVerdict("a", null, 10, citation)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DimensionVerdict("a", EvaluationLevel.LOW, 101, citation))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DimensionVerdict(" ", EvaluationLevel.LOW, 1, citation))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TeamEvaluation(java.util.Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
    var verdict = new DimensionVerdict("a", EvaluationLevel.LOW, 1, citation);
    assertThatThrownBy(() -> new TeamEvaluation(java.util.Map.of("b", verdict)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> TeamEvaluation.of(List.of(verdict, verdict)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(TurnCitation.excerpt(null)).isEmpty();
  }
}
