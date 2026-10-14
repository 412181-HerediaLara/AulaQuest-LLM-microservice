package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationEvaluationPromptsProfileTest {
  @Test
  void modularPromptIncludesCanonicalCompiledProfile() {
    CalibrationEvaluationPrompts prompts = new CalibrationEvaluationPrompts(new ObjectMapper());
    CalibrationCase item = new CalibrationCase(UUID.randomUUID(),
        new ObjectMapper().createObjectNode(), new ObjectMapper().createObjectNode(), Map.of(), Map.of());
    String compiled = "{\"profile\":{\"skills\":[\"versioned-snapshot\"]}}";

    String prompt = prompts.promptModular("rubric", item, java.util.List.of(), null,
        "c".repeat(64), compiled);

    assertThat(prompt).contains("PERFIL EFECTIVO COMPILADO", compiled);
  }
}
