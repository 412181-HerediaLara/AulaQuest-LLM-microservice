package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La calibración recorta la conversación igual que el evaluador de intentos: lo que se certifica es
 * lo que el evaluador recibe. */
class CalibrationEvaluationPromptsTranscriptBudgetTest {
  private static final int MAX_CHARS = 2_000;

  private final ObjectMapper mapper = new ObjectMapper();
  private final CalibrationEvaluationPrompts prompts = new CalibrationEvaluationPrompts(mapper, MAX_CHARS);

  private CalibrationCase longConversation() {
    ArrayNode transcript = mapper.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "mi respuesta de alumno, completa");
    transcript.addObject().put("role", "tutor").put("content", "x".repeat(10_000));
    return new CalibrationCase(UUID.randomUUID(), transcript, mapper.createObjectNode(), Map.of(), Map.of());
  }

  @Test
  void theStandardPromptTrimsTheTutorTurnsAndKeepsTheStudentOnes() {
    String prompt = prompts.prompt("rubric", longConversation());

    assertThat(prompt).contains("mi respuesta de alumno, completa").contains("recortado");
    assertThat(prompt.length()).isLessThan(5_000);
  }

  @Test
  void theModularPromptTrimsTheSameWay() {
    String prompt = prompts.promptModular("rubric", longConversation(), List.of(), null);

    assertThat(prompt).contains("mi respuesta de alumno, completa").contains("recortado");
    assertThat(prompt.length()).isLessThan(5_000);
  }

  @Test
  void aConversationWithinTheBudgetGoesUntouched() {
    ArrayNode transcript = mapper.createArrayNode();
    transcript.addObject().put("role", "tutor").put("content", "hola");
    var item = new CalibrationCase(UUID.randomUUID(), transcript, mapper.createObjectNode(), Map.of(), Map.of());

    assertThat(prompts.prompt("rubric", item)).contains(transcript.toString()).doesNotContain("recortado");
  }

  @Test
  void theDefaultConstructorUsesTheEvaluatorDefaultBudget() {
    var defaults = new CalibrationEvaluationPrompts(mapper);

    assertThat(defaults.prompt("rubric", longConversation())).doesNotContain("recortado");
  }

  @Test
  void theTeamPromptTrimsTheConversationAndCarriesTheTeacherRulesSectionWhenThereIsOne() {
    String rules = "\nREGLAS DEL DOCENTE:\n- [docente:r1] Criterio.\n";

    String prompt = prompts.promptTeam("rubric", longConversation(),
        new CalibrationEvaluationPrompts.TeamExtras(null, List.of(), null, rules), List.of("design"),
        CalibrationEvaluationPrompts.PromptPackage.FULL);

    assertThat(prompt).contains("mi respuesta de alumno, completa").contains("recortado")
        .contains("[docente:r1] Criterio.");
    assertThat(prompt.length()).isLessThan(6_000);
    assertThat(prompts.promptTeam("rubric", longConversation(), null, List.of(), null, List.of("design")))
        .doesNotContain("REGLAS DEL DOCENTE");
    // El modo BASE (sin paquete) omite también la sección de reglas del docente.
    assertThat(prompts.promptTeam("rubric", longConversation(),
        new CalibrationEvaluationPrompts.TeamExtras("instrucciones", List.of(), null, rules), List.of("design"),
        CalibrationEvaluationPrompts.PromptPackage.BASE)).doesNotContain("REGLAS DEL DOCENTE")
        .doesNotContain("instrucciones");
  }
}
