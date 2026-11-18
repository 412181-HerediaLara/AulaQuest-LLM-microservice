package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationEvaluationPromptsTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final CalibrationEvaluationPrompts prompts = new CalibrationEvaluationPrompts(mapper);

  @Test
  void standardRubricPromptCarriesTheTeacherInstructionsBeforeTheConversation() {
    String teacher = "Priorizar autonomía.";
    var item = new CalibrationCase(UUID.randomUUID(), mapper.createArrayNode(),
        mapper.createObjectNode(), Map.of(), Map.of());

    String prompt = prompts.prompt("rubric", item, teacher);

    assertThat(prompt).contains("rúbrica:\nrubric\n\nINSTRUCCIONES DOCENTE:\n<prompt_docente>\n" + teacher
        + "\n</prompt_docente>\nConversación:");
    assertThat(prompt).contains("cada unitId debe ser exactamente uno de [");
  }

  @Test
  void standardRubricPromptWithoutTeacherInstructionsStaysAsBefore() {
    var item = new CalibrationCase(UUID.randomUUID(), mapper.createArrayNode(),
        mapper.createObjectNode(), Map.of(), Map.of());

    for (String teacher : new String[] {null, "", " \n\t"}) {
      assertThat(prompts.prompt("rubric", item, teacher))
          .isEqualTo(prompts.prompt("rubric", item))
          .contains("rúbrica:\nrubric\nConversación:")
          .doesNotContain("INSTRUCCIONES DOCENTE");
    }
  }

  @Test
  void absentTeacherInstructionsAreOmittedFromBothPrompts() {
    var item = new CalibrationCase(UUID.randomUUID(), mapper.createArrayNode(),
        mapper.createObjectNode(), Map.of(), Map.of());

    for (String teacher : new String[] {null, "", " \n\t"}) {
      assertThat(prompts.promptModular("rubric", item, List.of(), teacher))
          .doesNotContain("INSTRUCCIONES DOCENTE");
    }
  }

  @Test
  void standardRubricPromptCarriesTheActiveSkillsBeforeTheConversation() {
    var item = new CalibrationCase(UUID.randomUUID(), mapper.createArrayNode(),
        mapper.createObjectNode(), Map.of(), Map.of());
    var skill = new ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill(
        "niveles", "Niveles de Bloom", "Ante la duda, el nivel inferior.");

    String prompt = prompts.prompt("rubric", item, null, List.of(skill), null);

    assertThat(prompt)
        .contains("HABILIDADES TÉCNICAS ACTIVADAS PARA EL ANÁLISIS")
        .contains("Ante la duda, el nivel inferior.");
    assertThat(prompt.indexOf("HABILIDADES")).isLessThan(prompt.indexOf("Conversación:"));
  }

  @Test
  void standardRubricPromptCarriesTheCompiledProfileWhenTheRunHasOne() {
    var item = new CalibrationCase(UUID.randomUUID(), mapper.createArrayNode(),
        mapper.createObjectNode(), Map.of(), Map.of());

    assertThat(prompts.prompt("rubric", item, null, List.of(), "{\"skills\":[]}"))
        .contains("PERFIL EFECTIVO COMPILADO")
        .contains("{\"skills\":[]}");
    assertThat(prompts.prompt("rubric", item, null, List.of(), null))
        .isEqualTo(prompts.prompt("rubric", item));
  }
}
