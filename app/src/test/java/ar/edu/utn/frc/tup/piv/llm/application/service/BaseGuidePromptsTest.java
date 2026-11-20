package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationEvaluationPrompts.PromptPackage;
import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.ArbiterBrief;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.ArbiterPrompt;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.EvaluationTeamPrompt;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideHash;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La guía base va siempre y primero en todos los prompts del evaluador, con el orden de prioridad
 * piso → reglas aprobadas → skills del docente → criterio por defecto. */
class BaseGuidePromptsTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String GUIDE_TEXT = "**P1. Dueño.** GUIA-PISO-UNO\n\n**A1. Duda.** GUIA-CRITERIO-UNO";
  private static final BaseGuideContext GUIDE = new BaseGuideContext(3, BaseGuideHash.of(GUIDE_TEXT), GUIDE_TEXT);
  private static final String TEACHER = "INSTRUCCION-DEL-DOCENTE";
  private static final String RULES = "\nREGLAS-DEL-DOCENTE\n";
  private static final List<EffectiveDimension> DIMENSIONS = List.of(
      new EffectiveDimension("autonomy", "Autonomía", "Resuelve solo", Anchors.none(), new BigDecimal("100"),
          EffectiveDimension.Origin.OVERLAY));
  private static final List<CalibrationEvaluatorSkill> SKILLS =
      List.of(new CalibrationEvaluatorSkill("k", "Skill uno", "SKILL-DEL-DOCENTE"));

  private final CalibrationEvaluationPrompts prompts = new CalibrationEvaluationPrompts(JSON);

  private static CalibrationCase item() {
    return new CalibrationCase(UUID.randomUUID(), JSON.createArrayNode(), JSON.createObjectNode(), Map.of(),
        Map.of());
  }

  private static void inOrder(String prompt, String... markers) {
    int from = -1;
    for (String marker : markers) {
      int at = prompt.indexOf(marker);
      assertThat(at).as(marker).isGreaterThan(from);
      from = at;
    }
  }

  @Test
  void theAttemptPromptOfTheTeamCarriesTheGuideBeforeTheTeacherSkillsAndRules() {
    var rendered = EvaluationTeamPrompt.render(DIMENSIONS, "\nSKILL-DEL-DOCENTE\n", "\n" + TEACHER + "\n", RULES,
        GUIDE.section());

    assertThat(rendered.systemPrompt()).contains("GUIA-PISO-UNO").contains("GUIA-CRITERIO-UNO");
    inOrder(rendered.systemPrompt(), "- autonomy", "GUIA-PISO-UNO", TEACHER, "SKILL-DEL-DOCENTE", "REGLAS-DEL-DOCENTE",
        "Respondé únicamente un JSON");
    assertThat(rendered.systemPrompt()).contains("piso → reglas aprobadas del docente → skills del docente"
        + " → criterio por defecto");
    assertThat(EvaluationTeamPrompt.render(DIMENSIONS, "", "", "").systemPrompt()).doesNotContain("GUÍA BASE");
  }

  @Test
  void theArbiterSeesTheGuideAndCanCiteItsRules() {
    var rendered = EvaluationTeamPrompt.render(DIMENSIONS, "", "", "", GUIDE.section());
    var brief = new ArbiterBrief(rendered.baseContext(), "CONVERSACION");

    assertThat(ArbiterPrompt.systemPrompt(brief)).startsWith(ArbiterPrompt.systemPrompt())
        .contains("GUIA-PISO-UNO").contains("GUIA-CRITERIO-UNO");
    assertThat(GUIDE.arbiterRules()).extracting(rule -> rule.id()).containsExactly("P1", "A1");
  }

  @Test
  void theCalibrationTeamPromptCarriesTheGuideInTheFullAndTheBasePackages() {
    var extras = new CalibrationEvaluationPrompts.TeamExtras(TEACHER, SKILLS, null, RULES, GUIDE);

    String full = prompts.promptTeam("RUBRICA", item(), extras, List.of("autonomy"), PromptPackage.FULL);
    String base = prompts.promptTeam("RUBRICA", item(), extras, List.of("autonomy"), PromptPackage.BASE);

    inOrder(full, "RUBRICA", "GUIA-PISO-UNO", TEACHER, "SKILL-DEL-DOCENTE", "REGLAS-DEL-DOCENTE", "Conversación:");
    assertThat(base).contains("GUIA-PISO-UNO").contains("GUIA-CRITERIO-UNO")
        .doesNotContain(TEACHER).doesNotContain("SKILL-DEL-DOCENTE").doesNotContain("REGLAS-DEL-DOCENTE");
    assertThat(prompts.promptTeam("RUBRICA", item(), new CalibrationEvaluationPrompts.TeamExtras(TEACHER, SKILLS, null,
        ""), List.of("autonomy"), PromptPackage.FULL)).doesNotContain("GUÍA BASE");
  }

  @Test
  void theStandardCalibrationPromptCarriesTheGuideBeforeTheTeacherInstructionsInBothPackages() {
    String full = prompts.prompt("RUBRICA", item(), TEACHER, SKILLS, null, PromptPackage.FULL, GUIDE);
    String base = prompts.prompt("RUBRICA", item(), TEACHER, SKILLS, null, PromptPackage.BASE, GUIDE);

    inOrder(full, "RUBRICA", "GUIA-PISO-UNO", TEACHER, "SKILL-DEL-DOCENTE", "Conversación:");
    assertThat(base).contains("GUIA-PISO-UNO").doesNotContain(TEACHER);
    assertThat(prompts.prompt("RUBRICA", item(), TEACHER)).doesNotContain("GUÍA BASE");
  }

  @Test
  void theModularCalibrationPromptCarriesTheGuideBeforeTheTeacherInstructionsInBothPackages() {
    String full = prompts.promptModular("RUBRICA", item(), SKILLS, TEACHER, null, PromptPackage.FULL, GUIDE);
    String base = prompts.promptModular("RUBRICA", item(), SKILLS, TEACHER, null, PromptPackage.BASE, GUIDE);

    inOrder(full, "RUBRICA", "GUIA-PISO-UNO", TEACHER, "SKILL-DEL-DOCENTE", "Conversación:");
    assertThat(base).contains("GUIA-PISO-UNO").doesNotContain(TEACHER);
    assertThat(prompts.promptModular("RUBRICA", item(), SKILLS, TEACHER)).doesNotContain("GUÍA BASE");
  }

  @Test
  void theSingleCallAttemptPromptCanBeBuiltWithTheGuideFirst() {
    var rendered = ExplainedEvaluatorPrompt.render(DIMENSIONS,
        GUIDE.section() + ExplainedEvaluatorPrompt.teacherSection(TEACHER) + "\nSKILL-DEL-DOCENTE\n");

    inOrder(rendered.systemPrompt(), "GUIA-PISO-UNO", TEACHER, "SKILL-DEL-DOCENTE");
  }
}
