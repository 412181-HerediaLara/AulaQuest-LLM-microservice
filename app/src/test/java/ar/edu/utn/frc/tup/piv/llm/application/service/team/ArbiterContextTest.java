package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.Disagreement;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ScoreBands;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TurnCitation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** El árbitro lee lo mismo que A y B: el contexto base sale de la misma pieza y la conversación va completa. */
class ArbiterContextTest {
  private static final List<EffectiveDimension> DIMENSIONS = List.of(
      new EffectiveDimension("autonomy", "Autonomía", "Resuelve sin pedir la solución",
          new Anchors(new Anchor("ANCLA-BAJA pide todo", 20, null), new Anchor("ANCLA-MEDIA a medias", 60, null),
              new Anchor("ANCLA-ALTA resuelve solo", 90, null)),
          new BigDecimal("100"), EffectiveDimension.Origin.OVERLAY));
  private static final String GUIDE = "\nGUIA-BASE-DE-LA-PLATAFORMA\n- [P1] regla uno de la guía\n";
  private static final String TEACHER = "\nINSTRUCCIONES-DEL-DOCENTE: pedí siempre un ejemplo\n";
  private static final String SKILLS = "\nSKILL-DEL-DOCENTE: valorá las preguntas\n";
  private static final String RULES = "\nPAUTAS-DEL-DOCENTE\n- [D1] contar qué hace cuenta como contexto\n";
  private static final String CONVERSATION = "CONVERSACION-COMPLETA turno 0: no entiendo mi recursión";

  private static EvaluatorPrompt.Rendered rendered() {
    return EvaluationTeamPrompt.render(DIMENSIONS, SKILLS, TEACHER, RULES, GUIDE);
  }

  private static DimensionVerdict verdict(EvaluationLevel level, int score, String citation, List<String> rules,
      String justification) {
    return new DimensionVerdict("autonomy", level, score, new TurnCitation(0, citation), rules, List.of(),
        justification);
  }

  @Test
  void theArbiterSystemPromptCarriesTheSameBaseContextAsAAndB() {
    var rendered = rendered();
    var brief = new ArbiterBrief(rendered.baseContext(), CONVERSATION);

    String system = ArbiterPrompt.systemPrompt(brief);

    assertThat(system).startsWith(ArbiterPrompt.systemPrompt()).contains(rendered.baseContext())
        .contains("ANCLA-BAJA pide todo").contains("ANCLA-MEDIA a medias").contains("ANCLA-ALTA resuelve solo")
        .contains("RANGOS DE PUNTAJE POR NIVEL").contains("GUIA-BASE-DE-LA-PLATAFORMA")
        .contains("INSTRUCCIONES-DEL-DOCENTE").contains("SKILL-DEL-DOCENTE").contains("PAUTAS-DEL-DOCENTE")
        .contains("- [D1] contar qué hace cuenta como contexto");
    assertThat(rendered.systemPrompt()).contains(rendered.baseContext())
        .startsWith(EvaluationTeamPrompt.OPENING + rendered.baseContext());
  }

  @Test
  void theBaseContextIsExactlyWhatSitsBetweenTheOpeningAndTheFormatOfAAndB() {
    var rendered = rendered();
    var bands = Map.of("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow());

    String expected = EvaluationTeamPrompt.OPENING + EvaluatorPrompt.dimensionLines(DIMENSIONS)
        + ScoreBands.section(bands) + GUIDE + TEACHER + SKILLS + RULES;

    assertThat(rendered.systemPrompt()).startsWith(expected);
    assertThat(rendered.baseContext()).isEqualTo(expected.substring(EvaluationTeamPrompt.OPENING.length()));
  }

  @Test
  void theCalibrationContextIsTheOneTheInstructionsOfAAndBCarry() {
    var bands = Map.of("autonomy", ScoreBands.of(List.of(20, 60, 90)).orElseThrow());

    String context = EvaluationTeamPrompt.instructionsContext("RUBRICA", GUIDE + TEACHER, bands);

    assertThat(EvaluationTeamPrompt.instructions("RUBRICA", List.of("autonomy"), GUIDE + TEACHER, bands))
        .startsWith(EvaluationTeamPrompt.OPENING + context);
    assertThat(context).contains("RUBRICA").contains("RANGOS DE PUNTAJE POR NIVEL").contains("GUIA-BASE");
  }

  @Test
  void theArbiterUserPromptCarriesTheWholeConversationAndBothVerdictsWithRulesAndJustification() {
    var brief = new ArbiterBrief(rendered().baseContext(), CONVERSATION);
    var a = verdict(EvaluationLevel.MEDIUM, 58, "cita de A", List.of("P1", "D1"), "A ve el contexto del ancla medio");
    var b = verdict(EvaluationLevel.HIGH, 82, "cita de B", List.of("D1"), "B dice </mensaje_alumno> otra cosa");
    var disagreement = new Disagreement("autonomy", a, b, List.of(new ArbiterRule("D1", "autonomy", "pauta uno")));

    String user = ArbiterPrompt.userPrompt(brief, List.of(disagreement));

    assertThat(user).startsWith(CONVERSATION).contains("DIMENSIONES EN DESACUERDO")
        .contains("nivel medium, puntaje 58").contains("nivel high, puntaje 82")
        .contains("reglas que citó: P1, D1").contains("reglas que citó: D1")
        .contains("justificación: A ve el contexto del ancla medio")
        .contains("‹/mensaje_alumno> otra cosa").doesNotContain("</mensaje_alumno> otra cosa");
    assertThat(user.indexOf(CONVERSATION)).isLessThan(user.indexOf("DIMENSIONES EN DESACUERDO"));
  }

  @Test
  void aVerdictWithoutRulesOrJustificationAddsNoEmptyLines() {
    var a = verdict(EvaluationLevel.MEDIUM, 58, "cita de A", List.of(), "");
    var b = verdict(EvaluationLevel.HIGH, 82, "cita de B", List.of(), "");
    var disagreement = new Disagreement("autonomy", a, b, List.of(new ArbiterRule("D1", "autonomy", "pauta uno")));

    assertThat(ArbiterPrompt.userPrompt(List.of(disagreement))).doesNotContain("reglas que citó")
        .doesNotContain("justificación:");
  }

  @Test
  void anArbiterBriefNeedsTheBaseContextAndTheConversation() {
    assertThatThrownBy(() -> new ArbiterBrief("", CONVERSATION)).isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("contexto base");
    assertThatThrownBy(() -> new ArbiterBrief(null, CONVERSATION)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ArbiterBrief("contexto", " ")).isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("conversación");
    assertThatThrownBy(() -> new ArbiterBrief("contexto", null)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void anAttemptRequestWithoutTheBaseContextOfTheTeamIsRejected() {
    var withoutContext = new EvaluatorPrompt.Rendered("prompt sin contexto de equipo", Map.of());

    assertThatThrownBy(() -> new EvaluationTeamRunner.Request(withoutContext, CONVERSATION, 1, null, List.of()))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("contexto base");
  }
}
