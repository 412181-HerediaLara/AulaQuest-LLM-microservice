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
        "select_skill", "attach_skill_markdown", "request_cases", "set_skills_decision"}) {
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

    assertThat(prompt).contains("\"description\":\"<criterio o null>\"");
    assertThat(prompt).contains("{\"op\":\"select_skill\",\"key\":");
    assertThat(prompt).contains("cases\":[{\"targets\"");
    assertThat(prompt).doesNotContain("criterion");
  }
}
