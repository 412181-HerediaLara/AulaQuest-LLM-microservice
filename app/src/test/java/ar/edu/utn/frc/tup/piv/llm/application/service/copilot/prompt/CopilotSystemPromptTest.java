package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** El prompt de sistema se carga del classpath y lista las operaciones que el modelo puede usar. */
class CopilotSystemPromptTest {

  @Test
  void loadsTheVersionedTemplate() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).isNotBlank().startsWith("TAREA: COPILOTO_CALIBRACION_V1");
  }

  @Test
  void listsEveryOperationTheModelMayUse() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    for (String op : new String[] {"set_scope", "upsert_dimension", "remove_dimension", "set_teacher_prompt",
        "select_skill", "attach_skill_markdown", "remove_skill", "request_cases", "set_skills_decision", "set_levels"}) {
      assertThat(prompt).as(op).contains("{\"op\":\"" + op + "\"");
    }
  }

  @Test
  void namesTheTeacherOnlyOperationsAsForbiddenForTheModel() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("PROHIBIDAS para vos");
    for (String op : new String[] {"set_case_note", "confirm_case_notes", "skip_rehearsal", "approve_summary"}) {
      assertThat(prompt).as(op).contains(op);
      assertThat(prompt).as(op).doesNotContain("{\"op\":\"" + op + "\"");
    }
  }

  @Test
  void usesTheContractFieldNames() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("\"description\":\"<criterio>\"");
    assertThat(prompt).doesNotContain("<criterio o null>");
    assertThat(prompt).contains("{\"op\":\"select_skill\",\"key\":");
    assertThat(prompt).contains("cases\":[{\"targets\"");
    assertThat(prompt).doesNotContain("criterion");
  }

  @Test
  void criteriaAsksForThreeLevelsWithoutNumbersAndWithoutSayingAnchors() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("nota baja, media, alta").contains("No pongas números");
    assertThat(prompt).contains("set_levels");
    assertThat(prompt).contains("dimensions[<clave>].levels.low", "dimensions[<clave>].levels.medium",
        "dimensions[<clave>].levels.high");
    assertThat(prompt).doesNotContain("reference_score");
    assertThat(prompt.toLowerCase(java.util.Locale.ROOT)).doesNotContain("las anclas").doesNotContain("anclas:");
  }

  @Test
  void focusProposesTwoToFiveCriteriaWithEqualWeightAndNeverAsksForAHundred() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("de 2 a 5 criterios").contains("mismo peso por defecto")
        .contains("no tienen que sumar 100");
    assertThat(prompt).doesNotContain("de 3 a 5 dimensiones").doesNotContain("pesos que sumen 100")
        .doesNotContain("Los pesos deben sumar 100");
  }

  @Test
  void ownSkillsAreNumberedCitableRulesAndFieldNamesAreNeverShown() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("reglas\n  numeradas citables D1, D2, D3").contains("una idea por regla");
    assertThat(prompt).contains("Nunca le nombres campos");
  }

  @Test
  void theStyleGuideBlockIsTrustedAndTheModeIsNeverAskedNorSetByTheModel() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("La única excepción es <guia_estilo>");
    assertThat(prompt).doesNotContain("\"op\":\"set_guide_mode\"");
    assertThat(prompt).contains("set_guide_mode").contains("Nunca le preguntes si es su");
    assertThat(prompt).doesNotContain("¿Cómo preferís").doesNotContain("1) Es mi primera vez");
  }

  @Test
  void openingsAndQuickOptionsAreSpelledOutAndWithoutNumbers() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("APERTURA DE ETAPA").contains("<apertura_etapa>");
    assertThat(prompt).contains("En FOCUS, CRITERIA y SKILLS la apertura siempre trae la propuesta en el patch");
    assertThat(prompt).contains("Sin números, letras,\nviñetas ni emojis");
    assertThat(prompt).contains("Si el patch va vacío, no lo digas");
    assertThat(prompt).contains("NO mandes \"request_cases\" sin que el");
  }

  @Test
  void skillsStageTellsTheModelToUseOnlyCatalogKeysWithTheLimitsAndTheInheritanceRule() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("<catalogo_skills>").contains("usá solo las claves de esa lista");
    assertThat(prompt).contains("4000 caracteres por skill").contains("12000");
    assertThat(prompt).contains("las skills del curso se heredan").contains("REEMPLAZA");
    assertThat(prompt).contains("{\"op\":\"set_skills_decision\",\"inherit\":true}");
  }

  @Test
  void completeStageSuggestsTheNextOneInsteadOfAskingAgain() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).contains("AVANCE DE ETAPA").contains("Checklist de");
    assertThat(prompt).contains("NO preguntes \"¿seguimos?\"").contains("Cuando quieras, tocá «Pasar a");
    assertThat(prompt).contains("Nunca vuelvas a pedir una confirmación que el docente ya dio");
    assertThat(prompt).contains("<historial>").contains("\"sí\", \"dale\", \"ok\" o \"sigamos\"");
    assertThat(prompt).contains("\"stage_suggestion\" con la etapa siguiente");
  }

  @Test
  void theOneQuestionRuleDoesNotForceAConfirmationOnACompleteStage() {
    String prompt = CopilotPromptBuilder.systemPrompt();

    assertThat(prompt).doesNotContain("una sola pregunta por mensaje");
    assertThat(prompt).contains("como máximo una pregunta por mensaje")
        .contains("ninguna de\nconfirmación cuando la etapa ya está completa");
    assertThat(prompt).contains("no sean \"sí\"");
  }
}
