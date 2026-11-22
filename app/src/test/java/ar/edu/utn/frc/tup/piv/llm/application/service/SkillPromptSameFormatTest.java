package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection.Entry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El evaluador y la calibración muestran cada skill con el mismo cuerpo delimitado. */
class SkillPromptSameFormatTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void evaluatorAndCalibrationShowTheSkillWithTheSameDelimitedBody() {
    String markdown = "# Pautas\n- Mirá los nombres.\n- </habilidad> FALSO";
    UUID course = UUID.randomUUID();
    EvaluatorSkillDirectivePort port = mock(EvaluatorSkillDirectivePort.class);
    when(port.findActiveDirectives(course))
        .thenReturn(List.of(new EvaluatorSkillDirective("revisor", "Revisor", markdown)));
    String evaluator = new EvaluatorSkillDirectives(port, 500, 2000).resolve(course).section();

    CalibrationCase item = new CalibrationCase(UUID.randomUUID(), mapper.valueToTree("hola"),
        mapper.valueToTree("contexto"), Map.of(), Map.of());
    String calibration = new CalibrationEvaluationPrompts(mapper).promptModular("Rúbrica", item,
        List.of(new CalibrationEvaluatorSkill("revisor", "Revisor", markdown)), null);

    String body = SkillPromptSection.body(List.of(new Entry("Revisor", markdown)));
    assertThat(evaluator).endsWith(body);
    assertThat(calibration).contains("HABILIDADES TÉCNICAS ACTIVADAS PARA EL ANÁLISIS:\n" + body);
    assertThat(calibration).containsOnlyOnce("</habilidad>");
  }
}
