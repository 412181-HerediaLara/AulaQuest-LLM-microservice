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
  void proposalAndCalibrationShareTheExactTeacherInstructionsSection() {
    String teacher = "  Priorizar autonomía.\nValorar las preguntas.  ";
    var item = new CalibrationCase(UUID.randomUUID(), mapper.createArrayNode(),
        mapper.createObjectNode(), Map.of(), Map.of());
    String calibration = prompts.promptModular("rubric", item, List.of(), teacher, "hash");
    String proposal = prompts.modularInstructions("rubric", "hash", teacher);
    String section = "\nINSTRUCCIONES DOCENTE:\n" + teacher + "\n";

    assertThat(calibration.substring(0, calibration.indexOf("\nConversación:")))
        .isEqualTo(proposal.substring(0, proposal.indexOf("\nRespondé")));
    assertThat(proposal).contains(section);
    assertThat(calibration).contains(section);
  }

  @Test
  void absentTeacherInstructionsAreOmittedFromBothPrompts() {
    var item = new CalibrationCase(UUID.randomUUID(), mapper.createArrayNode(),
        mapper.createObjectNode(), Map.of(), Map.of());

    for (String teacher : new String[] {null, "", " \n\t"}) {
      assertThat(prompts.modularInstructions("rubric", "hash", teacher))
          .doesNotContain("INSTRUCCIONES DOCENTE");
      assertThat(prompts.promptModular("rubric", item, List.of(), teacher, "hash"))
          .doesNotContain("INSTRUCCIONES DOCENTE");
    }
  }
}
