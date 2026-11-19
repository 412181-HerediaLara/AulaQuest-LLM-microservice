package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationEvaluationPrompts.PromptPackage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationEffectPromptTest {
  @Test
  void baseOmitsTeacherPackageForEveryPromptFormat() {
    var json = new ObjectMapper();
    var prompts = new CalibrationEvaluationPrompts(json);
    var item = new CalibrationCase(UUID.randomUUID(), json.createArrayNode(), json.createObjectNode(),
        Map.of(), Map.of());
    var skills = List.of(new CalibrationEvaluatorSkill("s", "Skill", "instruccion skill"));
    var base = List.of(
        prompts.prompt("rubrica base", item, "instruccion docente", skills, "perfil secreto", PromptPackage.BASE),
        prompts.promptModular("rubrica base", item, skills, "instruccion docente", "perfil secreto",
            PromptPackage.BASE),
        prompts.promptTeam("rubrica base", item, "instruccion docente", skills, "perfil secreto",
            List.of("conceptual"), PromptPackage.BASE));
    assertThat(base).allSatisfy(prompt -> assertThat(prompt).contains("rubrica base")
        .doesNotContain("instruccion docente", "instruccion skill", "perfil secreto"));
    assertThat(prompts.promptTeam("rubrica base", item, "instruccion docente", skills, "perfil secreto",
        List.of("conceptual"), PromptPackage.FULL))
        .contains("instruccion docente", "instruccion skill", "perfil secreto");
  }
}
