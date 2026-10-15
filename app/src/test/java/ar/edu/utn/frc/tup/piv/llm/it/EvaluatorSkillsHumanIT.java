package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * IT E2E de los endpoints de evaluator-skills (US G03 / #1450-1453): catálogo, lectura y
 * actualización de skills por curso, y su consumo por el ejecutor de calibración modular vía {@link
 * EvaluatorSkillRepository#findActiveByCourse}.
 *
 * <p>La semilla se define en {@code V42__evaluator_skills_schema.sql}: {@code code_quality} y
 * {@code test_runner} tienen {@code enabled_by_default=true}; {@code student_autonomy} y {@code
 * architecture_linter} {@code false}.
 */
class EvaluatorSkillsHumanIT extends AbstractIntegrationIT {

  @Autowired EvaluatorSkillRepository repository;

  @Test
  void catalogListsSeededSkillsWithEnabledByDefaultState() throws Exception {
    mvc.perform(asHumanTeacher(get("/api/llm/evaluator-skills"), UUID.randomUUID()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(4))
        // order by skill_key (alfabético): architecture_linter, code_quality, student_autonomy,
        // test_runner
        .andExpect(jsonPath("$[0].skill_key").value("architecture_linter"))
        .andExpect(jsonPath("$[0].is_active").value(false))
        .andExpect(jsonPath("$[1].skill_key").value("code_quality"))
        .andExpect(jsonPath("$[1].is_active").value(true))
        .andExpect(jsonPath("$[2].skill_key").value("student_autonomy"))
        .andExpect(jsonPath("$[2].is_active").value(false))
        .andExpect(jsonPath("$[3].skill_key").value("test_runner"))
        .andExpect(jsonPath("$[3].is_active").value(true));
  }

  @Test
  void courseSkillsDefaultToEnabledByDefaultThenUpdateReplacesActiveSet() throws Exception {
    UUID course = UUID.randomUUID();

    mvc.perform(asHumanTeacher(get("/api/llm/courses/" + course + "/evaluator-skills"), course))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(4))
        .andExpect(jsonPath("$[1].skill_key").value("code_quality"))
        .andExpect(jsonPath("$[1].is_active").value(true))
        .andExpect(jsonPath("$[3].skill_key").value("test_runner"))
        .andExpect(jsonPath("$[3].is_active").value(true));

    mvc.perform(
            asHumanTeacher(put("/api/llm/courses/" + course + "/evaluator-skills"), course)
                .content("{\"active_skill_keys\":[\"student_autonomy\",\"architecture_linter\"]}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(4))
        .andExpect(jsonPath("$[0].skill_key").value("architecture_linter"))
        .andExpect(jsonPath("$[0].is_active").value(true))
        .andExpect(jsonPath("$[1].skill_key").value("code_quality"))
        .andExpect(jsonPath("$[1].is_active").value(false))
        .andExpect(jsonPath("$[2].skill_key").value("student_autonomy"))
        .andExpect(jsonPath("$[2].is_active").value(true))
        .andExpect(jsonPath("$[3].skill_key").value("test_runner"))
        .andExpect(jsonPath("$[3].is_active").value(false));

    // Persistencia: el mismo set activo que consume el ejecutor modular (CA3).
    assertThat(repository.findActiveSkillKeysByCourse(course))
        .containsExactly("architecture_linter", "student_autonomy");
  }

  @Test
  void unknownSkillKeyIsRejectedWith422() throws Exception {
    UUID course = UUID.randomUUID();
    mvc.perform(
            asHumanTeacher(put("/api/llm/courses/" + course + "/evaluator-skills"), course)
                .content("{\"active_skill_keys\":[\"no-such-skill\"]}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_UNKNOWN_SKILL_KEY"));
  }

  @Test
  void teacherCannotReadOrUpdateSkillsOfAnotherCourse() throws Exception {
    UUID mine = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    String url = "/api/llm/courses/" + other + "/evaluator-skills";

    mvc.perform(asHumanTeacher(get(url), mine)).andExpect(status().isForbidden());

    mvc.perform(asHumanTeacher(put(url), mine).content("{\"active_skill_keys\":[\"code_quality\"]}"))
        .andExpect(status().isForbidden());
  }
}
