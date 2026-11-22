package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterSide;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbitrationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationTeamParser;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ScoreBands;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamEvaluation;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TurnCitation;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** El evaluador no tiene notas fijas: ningún texto del prompt ni camino del equipo pone, copia o reemplaza la
 * nota del modelo por la nota de referencia del ancla. */
class ScoreFidelityTest {
  private static final List<EffectiveDimension> THREE_ANCHORS = List.of(
      new EffectiveDimension("autonomy", "Autonomía", "Resuelve sin pedir la solución",
          new Anchors(new Anchor("pide todo", 20, null), new Anchor("a medias", 60, null),
              new Anchor("resuelve solo", 90, null)),
          new BigDecimal("100"), EffectiveDimension.Origin.OVERLAY));
  /** Frases que mandarían al modelo a poner la nota de referencia del ancla como puntaje. */
  private static final Pattern ORDERS_THE_ANCHOR_NOTE = Pattern.compile(
      "(puntaje|nota)\\s+(es|sea|ser[aá]|va|debe ser|queda)\\s+(en\\s+)?(la\\s+)?nota de referencia"
          + "|pon[eé]\\s+(la\\s+)?nota de referencia|copi[aá]\\s+(la\\s+)?nota de referencia"
          + "|us[aá]\\s+(la\\s+)?nota de referencia\\s+como\\s+(puntaje|nota)",
      Pattern.CASE_INSENSITIVE);
  private static final TurnCitation CITE = new TurnCitation(1, "probé con un print");

  private static DimensionVerdict verdict(EvaluationLevel level, int score) {
    return new DimensionVerdict("autonomy", level, score, CITE);
  }

  private static TeamResult assemble(DimensionVerdict a, DimensionVerdict b, ArbiterDecision decision) {
    var rubric = new EvaluatorPrompt.Rendered("prompt", Map.of("autonomy", new BigDecimal("100")));
    Repetition repetition = new Repetition(Map.of("autonomy", a.score()), a.score());
    var scoring = new TeamAssembly.Scoring(Map.of("autonomy", a.score()), a.score(), List.of(repetition, repetition),
        List.of(), false);
    var arbitration = new ArbitrationResult(Map.of("autonomy", decision));
    var members = new TeamAssembly.Members(TeamEvaluation.of(List.of(a)), TeamEvaluation.of(List.of(b)), arbitration);
    return TeamAssembly.assemble(new TeamAssembly.Input(rubric, scoring, members), null, List.of());
  }

  @Test
  void noPromptOrdersTheModelToPutTheReferenceNoteOfTheAnchor() {
    var ranges = ScoreBands.section(Map.of("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow()));
    String[] prompts = {
        EvaluationTeamPrompt.render(THREE_ANCHORS).systemPrompt(),
        EvaluationTeamPrompt.instructions("AUTONOMY (peso 100): x", List.of("AUTONOMY"), "",
            Map.of("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow())),
        ArbiterPrompt.systemPrompt(),
        ranges};

    for (String prompt : prompts) {
      assertThat(ORDERS_THE_ANCHOR_NOTE.matcher(prompt).find())
          .as("el prompt manda poner la nota de referencia: %s", ORDERS_THE_ANCHOR_NOTE.matcher(prompt)
              .results().map(found -> found.group()).toList())
          .isFalse();
    }
  }

  @Test
  void theTeamPromptSaysTheReferenceNoteIsOnlyATypicalCenterThatTheEvidenceDecides() {
    assertThat(EvaluationTeamPrompt.render(THREE_ANCHORS).systemPrompt())
        .contains("no es una nota obligada ni un valor por defecto")
        .contains("lo decide la evidencia, no el número");
  }

  @Test
  void whenAAndBAgreeOnTheLevelTheScoreIsAsOwnNotTheAnchorNote() {
    var result = assemble(verdict(EvaluationLevel.MEDIUM, 52), verdict(EvaluationLevel.MEDIUM, 52),
        new ArbiterDecision.Chosen(ArbiterSide.A, "rubrica"));

    assertThat(result.published()).containsEntry("autonomy", 52);
  }

  @Test
  void aDoubtKeepsTheScoreOfAAndNotTheLowerOfAAndBNorTheAnchorNote() {
    var result = assemble(verdict(EvaluationLevel.HIGH, 83), verdict(EvaluationLevel.MEDIUM, 47),
        new ArbiterDecision.Doubt("no está claro"));

    assertThat(result.doubtful()).isTrue();
    assertThat(result.published()).containsEntry("autonomy", 83);
  }

  @Test
  void whenTheArbiterChoosesBTheScoreIsTheOneBGaveNotTheAnchorNoteOfItsLevel() {
    var result = assemble(verdict(EvaluationLevel.HIGH, 83), verdict(EvaluationLevel.MEDIUM, 47),
        new ArbiterDecision.Chosen(ArbiterSide.B, "rubrica", "el ancla medio describe lo observado"));

    assertThat(result.published()).containsEntry("autonomy", 47);
    assertThat(result.overall()).isNull();
  }

  @Test
  void aScoreInsideTheRangeOfItsLevelIsNeverTouchedAndOneOutsideGoesToTheEdgeNotToTheAnchorNote() {
    var bands = Map.of("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow());
    String inside = response("medium", 47);
    String outside = response("high", 70);

    assertThat(EvaluationTeamParser.parse(inside, List.of("autonomy"), 3, bands).verdicts().get("autonomy").score())
        .isEqualTo(47);
    assertThat(EvaluationTeamParser.parse(outside, List.of("autonomy"), 3, bands).verdicts().get("autonomy").score())
        .isEqualTo(76).isNotEqualTo(90);
  }

  private static String response(String level, int score) {
    return "{\"schemaVersion\":\"team-1.0\",\"dimensions\":[{\"unitId\":\"autonomy\",\"level\":\"" + level
        + "\",\"score\":" + score + ",\"citation\":{\"turn\":1,\"text\":\"probé con un print\"}}]}";
  }
}
