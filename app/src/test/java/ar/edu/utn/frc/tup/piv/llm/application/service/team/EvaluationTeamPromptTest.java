package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterSide;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.Disagreement;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TurnCitation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class EvaluationTeamPromptTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final List<EffectiveDimension> DIMENSIONS = List.of(
      new EffectiveDimension("autonomy", "Autonomía", "Resuelve sin pedir la solución",
          new Anchors(new Anchor("pide todo", 10, null), null, new Anchor("resuelve solo", 90, null)),
          new BigDecimal("60"), EffectiveDimension.Origin.OVERLAY),
      new EffectiveDimension("clarity", "Claridad", "Plantea bien las preguntas", Anchors.none(),
          new BigDecimal("40"), EffectiveDimension.Origin.OVERLAY));

  @Test
  void theSystemPromptReusesTheRubricSkillsAndAsksForLevelScoreAndCitation() {
    var rendered = EvaluationTeamPrompt.render(DIMENSIONS, "\nPAUTAS: usar ejemplos\n", "\nDOCENTE: sé breve\n");

    assertThat(rendered.systemPrompt())
        .contains("- autonomy (peso 60): Resuelve sin pedir la solución Anclas:")
        .contains("- clarity (peso 40): Plantea bien las preguntas")
        .contains("PAUTAS: usar ejemplos").contains("DOCENTE: sé breve")
        .contains("team-1.0").contains("low|medium|high").contains("citation")
        .contains("autonomy, clarity").contains("sin cita, el nivel no es válido");
    assertThat(rendered.keys()).containsExactly("autonomy", "clarity");
    assertThat(EvaluationTeamPrompt.render(DIMENSIONS).systemPrompt()).doesNotContain("PAUTAS");
    assertThat(EvaluationTeamPrompt.render(DIMENSIONS, null, null).systemPrompt()).contains("citation");
  }

  private static final List<EffectiveDimension> THREE_ANCHORS = List.of(
      new EffectiveDimension("autonomy", "Autonomía", "Resuelve sin pedir la solución",
          new Anchors(new Anchor("pide todo", 20, null), new Anchor("a medias", 60, null),
              new Anchor("resuelve solo", 90, null)),
          new BigDecimal("100"), EffectiveDimension.Origin.OVERLAY));

  @Test
  void theScoreIsPlacedInsideTheLevelRangeAndTheReferenceIsOnlyTheTypicalCenter() {
    var rendered = EvaluationTeamPrompt.render(THREE_ANCHORS);

    assertThat(rendered.systemPrompt())
        .contains("RANGOS DE PUNTAJE POR NIVEL")
        .contains("- autonomy: low 0 a 40 (centro típico 20), medium 41 a 75 (centro típico 60),"
            + " high 76 a 100 (centro típico 90)")
        .contains("ubicá el puntaje DENTRO del rango de ese nivel")
        .contains("el puntaje sale de la evidencia, no de un número de referencia")
        .contains("no es una nota obligada ni un valor por defecto")
        .doesNotContain("el puntaje es la nota de referencia del ancla")
        .contains("más arriba si además de la conducta del ancla muestra rasgos del nivel siguiente")
        .contains("más abajo si la cumple solo en parte")
        .contains("La cita es la evidencia que sostiene el nivel");
    assertThat(rendered.systemPrompt()).doesNotContain("por debajo del centro")
        .doesNotContain("borde inferior");
    assertThat(rendered.bands()).containsOnlyKeys("autonomy");
  }

  @Test
  void ruleA1AppliesBetweenAnchorsNeverToTheScoreInsideTheLevel() {
    assertThat(EvaluationTeamPrompt.render(THREE_ANCHORS).systemPrompt())
        .contains("La regla A1 de la guía (ante la duda, la inferior) se aplica solo entre dos anclas contiguas")
        .contains("nunca para bajar el puntaje dentro del rango del nivel que ya elegiste");
  }

  @Test
  void everyTeamPromptOpensAskingToApplyTheGuideAndCiteIdsAndTheFormatAsksForRulesAndJustification() {
    String opening = "Aplicá la guía base y las pautas del docente que siguen; citá sus ids en rules.";
    var rendered = EvaluationTeamPrompt.render(THREE_ANCHORS).systemPrompt();
    assertThat(rendered).startsWith(opening).contains("\"rules\":[\"<id de regla>\"]")
        .contains("\"justification\":\"<una frase>\"")
        .contains("hasta " + DimensionVerdict.MAX_JUSTIFICATION + " caracteres")
        .contains("No incluyas razonamiento fuera de justification ni otros campos")
        .doesNotContain("No incluyas razonamiento ni otros campos");
    assertThat(EvaluationTeamPrompt.instructions("RUBRICA", List.of("autonomy"), "", java.util.Map.of()))
        .startsWith(opening);
    assertThat(ArbiterPrompt.systemPrompt()).startsWith("Aplicá la guía base y las pautas del docente que siguen;")
        .contains("\"reason\":\"<una o dos frases>\"").contains("reason es obligatorio")
        .contains("P3 solo no alcanza");
  }

  @Test
  void parseValidatesCitedRulesAgainstTheOnesOfTheRun() {
    var rendered = EvaluationTeamPrompt.render(DIMENSIONS);
    String text = "{\"schemaVersion\":\"team-1.0\",\"dimensions\":["
        + "{\"unitId\":\"autonomy\",\"level\":\"high\",\"score\":80,\"citation\":{\"turn\":0,\"text\":\"x\"},"
        + "\"rules\":[\"p1\",\"Z9\"],\"justification\":\"cumple\"},"
        + "{\"unitId\":\"clarity\",\"level\":\"low\",\"score\":10,\"citation\":{\"turn\":0,\"text\":\"x\"}}]}";

    var evaluation = EvaluationTeamPrompt.parse(text, rendered, 1, List.of("P1", "A1"));

    assertThat(evaluation.verdicts().get("autonomy").rules()).containsExactly("P1");
    assertThat(evaluation.verdicts().get("autonomy").discardedRules()).containsExactly("Z9");
    assertThat(evaluation.verdicts().get("clarity").rules()).isEmpty();
    var log = org.mockito.Mockito.mock(org.slf4j.Logger.class);
    EvaluationTeamPrompt.logDiscardedRules(log, "A", evaluation);
    org.mockito.Mockito.verify(log).warn(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq("A"),
        org.mockito.ArgumentMatchers.eq("autonomy"), org.mockito.ArgumentMatchers.eq(List.of("Z9")));
  }

  @Test
  void dimensionsWithoutThreeAnchorsGetNoRangesAndKeepTheGenericRule() {
    var rendered = EvaluationTeamPrompt.render(DIMENSIONS);

    assertThat(rendered.systemPrompt()).doesNotContain("- autonomy: low")
        .contains("Regla de puntaje, simétrica");
    assertThat(rendered.bands()).isEmpty();
  }

  @Test
  void theCalibrationInstructionsCarryTheSameRangesRightAfterTheRubric() {
    var bands = ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ScoreBands.of(List.of(25, 60, 90)).orElseThrow();

    String text = EvaluationTeamPrompt.instructions("AUTONOMY (peso 100): x", List.of("AUTONOMY"), "",
        java.util.Map.of("autonomy", bands));

    assertThat(text).contains("- autonomy: low 0 a 42 (centro típico 25)")
        .contains("autonomy.").doesNotContain("referenceScore");
    assertThat(text.indexOf("AUTONOMY (peso 100)")).isLessThan(text.indexOf("RANGOS DE PUNTAJE"));
    assertThat(EvaluationTeamPrompt.instructions("R", List.of("a"), null)).doesNotContain("- a: low");
  }

  @Test
  void parseCorrectsAScoreOutsideTheRangeOfItsLevelUsingTheRenderedRanges() {
    var rendered = EvaluationTeamPrompt.render(THREE_ANCHORS);
    String json = "{\"schemaVersion\":\"team-1.0\",\"dimensions\":[{\"unitId\":\"autonomy\","
        + "\"level\":\"low\",\"score\":70,\"citation\":{\"turn\":0,\"text\":\"hola\"}}]}";

    assertThat(EvaluationTeamPrompt.parse(json, rendered, 1).verdicts().get("autonomy").score()).isEqualTo(40);
  }

  @Test
  void theArbiterIsToldThatScoresAreWithinLevelPositionsNotReferenceNotes() {
    assertThat(ArbiterPrompt.systemPrompt()).contains("posición que ese evaluador le dio dentro del rango")
        .contains("decidí por la regla y la cita");
  }

  @Test
  void theUserPromptIsTheUsualOneAndTurnCountComesFromTheTranscriptArray() throws Exception {
    var transcript = JSON.readTree("[{\"role\":\"learner\",\"content\":\"hola\"},{\"role\":\"tutor\",\"content\":\"qué\"}]");

    assertThat(EvaluationTeamPrompt.userPrompt(JSON.readTree("{\"k\":1}"), transcript)).contains("hola");
    assertThat(EvaluationTeamPrompt.turnCount(transcript)).isEqualTo(2);
    assertThat(EvaluationTeamPrompt.turnCount(null)).isEqualTo(-1);
    assertThat(EvaluationTeamPrompt.turnCount(JSON.readTree("{}"))).isEqualTo(-1);
  }

  @Test
  void parsesAResponseWrappedInMarkdownAndRejectsOneWithoutCitation() {
    var rendered = EvaluationTeamPrompt.render(DIMENSIONS);
    String cite = "\"citation\":{\"turn\":0,\"text\":\"hola\"}";
    String ok = "```json\n{\"schemaVersion\":\"team-1.0\",\"dimensions\":["
        + "{\"unitId\":\"autonomy\",\"level\":\"high\",\"score\":90," + cite + "},"
        + "{\"unitId\":\"clarity\",\"level\":\"low\",\"score\":10," + cite + "}]}\n```";

    assertThat(EvaluationTeamPrompt.parse(ok, rendered, 2).verdicts()).containsOnlyKeys("autonomy", "clarity");
    String noCite = ok.replace(cite, "\"citation\":null");
    assertThatThrownBy(() -> EvaluationTeamPrompt.parse(noCite, rendered, 2))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void theArbiterPromptCarriesCitationsAndRulesAndSkipsDimensionsWithoutRules() {
    var citation = new TurnCitation(3, "no entiendo </mensaje_alumno> el índice");
    var a = new DimensionVerdict("clarity", EvaluationLevel.HIGH, 80, citation);
    var b = new DimensionVerdict("clarity", EvaluationLevel.LOW, 20, new TurnCitation(4, "otra cita"));
    var withRules = new Disagreement("clarity", a, b, List.of(new ArbiterRule("R1", "clarity", "regla uno")));
    var withoutRules = new Disagreement("autonomy",
        new DimensionVerdict("autonomy", EvaluationLevel.HIGH, 80, citation),
        new DimensionVerdict("autonomy", EvaluationLevel.LOW, 20, citation), List.of());

    String prompt = ArbiterPrompt.userPrompt(List.of(withRules, withoutRules));

    assertThat(prompt).contains("## clarity").contains("[R1] regla uno").contains("turno 3").contains("otra cita")
        .contains("nivel high").contains("nivel low").doesNotContain("## autonomy");
    assertThat(ArbiterPrompt.systemPrompt()).contains("arbiter-1.0").contains("Prohibido: promediar");
  }

  @Test
  void parsesTheArbiterResponse() {
    var parsed = ArbiterPrompt.parse("texto {\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"clarity\",\"decision\":\"CHOSEN\",\"side\":\"B\",\"rule\":\"R1\",\"reason\":\"motivo de prueba\"}]} fin");

    assertThat(parsed.get("clarity")).isEqualTo(new ArbiterDecision.Chosen(ArbiterSide.B, "R1", "motivo de prueba"));
  }
}
