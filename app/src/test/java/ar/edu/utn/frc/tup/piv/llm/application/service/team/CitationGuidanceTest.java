package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.resource.ClasspathPlatformBaseGuide;
import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.DimensionVerdict;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.Disagreement;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TurnCitation;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Cómo se cita (variante D2): lista cerrada de ids y turno del alumno, en el prompt de A, B y el árbitro. */
class CitationGuidanceTest {
  private static final List<EffectiveDimension> THREE_ANCHORS = List.of(
      new EffectiveDimension("autonomy", "Autonomía", "Resuelve sin pedir la solución",
          new Anchors(new Anchor("pide todo", 20, null), new Anchor("a medias", 60, null),
              new Anchor("resuelve solo", 90, null)),
          new BigDecimal("100"), EffectiveDimension.Origin.OVERLAY));
  private static final String TEACHER_RULES = "\nPAUTAS DEL DOCENTE:\n- [D1] contar qué hace cuenta\n"
      + "- [D2] describir el problema cuenta\n- [docente:7f3a] (autonomy) regla aprobada\n";

  private static String guideSection() {
    return new BaseGuideContext(1, "hash", new ClasspathPlatformBaseGuide().text()).section();
  }

  private static String teamPrompt() {
    return EvaluationTeamPrompt.render(THREE_ANCHORS, "", "", TEACHER_RULES, guideSection()).systemPrompt();
  }

  @Test
  void theCitedTurnIndexCountsEveryTurnAndMustBeAStudentTurnWhoseTextIsTheQuote() {
    assertThat(teamPrompt())
        .contains("contando TODOS los turnos en el orden del arreglo, también los del tutor: el primer turno es el 0")
        .contains("El turno citado tiene que ser uno escrito por el alumno")
        .contains("fragmento textual de ESE turno (no del anterior ni del siguiente)")
        .doesNotContain("del turno del alumno dentro de la transcripción");
  }

  @Test
  void theTeamPromptOffersAClosedListWithTheIdsOfItsOwnSections() {
    assertThat(teamPrompt()).contains("Lista cerrada de ids que podés citar: P1, P2, P3, P4, P5, A1, A2, A3, A4, A5,"
        + " A6, D1, D2, docente:7f3a. Se citan tal cual figuran, sin prefijos ni sufijos y sin inventar ids");
  }

  @Test
  void withoutSectionsThatOfferRulesThereIsNoClosedList() {
    assertThat(EvaluationTeamPrompt.render(THREE_ANCHORS).systemPrompt()).doesNotContain("Lista cerrada de ids");
    assertThat(EvaluationTeamPrompt.render(THREE_ANCHORS, "", "instrucciones sin ids", "", "")
        .systemPrompt()).doesNotContain("Lista cerrada de ids");
  }

  @Test
  void theCalibrationInstructionsCarryTheSameClosedList() {
    String instructions = EvaluationTeamPrompt.instructions("- autonomy: rúbrica", List.of("autonomy"),
        guideSection() + TEACHER_RULES);

    assertThat(instructions).contains("Lista cerrada de ids que podés citar: P1, P2, P3, P4, P5, A1, A2, A3, A4, A5,"
        + " A6, D1, D2, docente:7f3a.");
  }

  @Test
  void theArbiterGetsTheClosedListOfEachDimensionAndIsToldNotToAddTheLevelToTheRuleId() {
    var citation = new TurnCitation(2, "cita");
    var disagreement = new Disagreement("autonomy",
        new DimensionVerdict("autonomy", EvaluationLevel.HIGH, 80, citation),
        new DimensionVerdict("autonomy", EvaluationLevel.LOW, 20, citation),
        List.of(new ArbiterRule("rubrica", null, "anclas"), new ArbiterRule("A5", null, "poca conversación"),
            new ArbiterRule("D1", null, "pauta")));

    assertThat(ArbiterPrompt.userPrompt(List.of(disagreement)))
        .contains("Ids que podés citar en rule para esta dimensión (lista cerrada, tal cual): rubrica, A5, D1");
    assertThat(ArbiterPrompt.systemPrompt())
        .contains("citá el id tal como figura en la lista de la dimensión, sin agregarle el nombre del nivel ni de la"
            + " dimensión")
        .contains("para apoyarte en un ancla citá la regla de la rúbrica y nombrá el ancla en reason")
        .contains("Un id que no figure en esa lista anula tu decisión");
  }
}
