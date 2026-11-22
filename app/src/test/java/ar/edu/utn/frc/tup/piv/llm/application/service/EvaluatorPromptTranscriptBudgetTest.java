package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** El armado del prompt aplica el tope de la transcripción: el alumno va completo. */
class EvaluatorPromptTranscriptBudgetTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void theUserPromptTrimsTheTutorAndKeepsEveryStudentTurn() {
    String student = "mi respuesta completa";
    var transcript = mapper.createArrayNode()
        .add(mapper.createObjectNode().put("role", "student").put("content", student))
        .add(mapper.createObjectNode().put("role", "tutor").put("content", "T".repeat(6_000)));

    String prompt = EvaluatorPrompt.userPrompt(mapper.createObjectNode(), transcript, 2_000);

    assertThat(prompt).contains(student).contains("caracteres…]");
    assertThat(prompt).doesNotContain("T".repeat(3_000));
  }

  @Test
  void theDefaultOverloadUsesTheProvisionalLimit() {
    var transcript = mapper.createArrayNode()
        .add(mapper.createObjectNode().put("role", "tutor").put("content", "T".repeat(70_000)));

    assertThat(EvaluatorPrompt.userPrompt(mapper.createObjectNode(), transcript)).contains("caracteres…]");
  }
}
