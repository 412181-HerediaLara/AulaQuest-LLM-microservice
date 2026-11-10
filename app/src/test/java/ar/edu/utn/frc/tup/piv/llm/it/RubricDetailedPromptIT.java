package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.TestPropertySource;

/** Prompt detallado aprobado contra Postgres real (V172): se guarda en
 * borrador, la calibración lo prefiere al crudo y publicado no se toca. */
@TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
class RubricDetailedPromptIT extends AbstractIntegrationIT {

  private UUID draftRubric(UUID course) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families (id, scope, course_id, next_version, created_by_user_id, organization_id)"
        + " values (?, 'COURSE', ?, 2, ?, 'a0000000-0000-4000-8000-000000000001')", family, course, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind, user_prompt,"
        + " created_by_user_id) values (?, ?, 1, 'Rúbrica', 'MODULAR_CUSTOM', 'prompt crudo', ?)",
        version, family, TEACHER);
    return version;
  }

  @Test
  void theTeacherApprovesItInDraftAndItIsFrozenOncePublished() throws Exception {
    UUID course = UUID.randomUUID();
    UUID version = draftRubric(course);
    String path = "/api/llm/courses/" + course + "/rubrics/" + version + "/detailed-prompt";
    mvc.perform(asHumanTeacher(get(path), course)).andExpect(status().isNotFound());

    var approved = body(mvc.perform(asHumanTeacher(put(path), course)
        .content("{\"detailed_prompt\":\"Evaluá la autonomía con estas anclas\"}")).andExpect(status().isOk()));

    assertThat(approved.path("origin").asText()).isEqualTo("EDITED");
    assertThat(body(mvc.perform(asHumanTeacher(get(path), course)).andExpect(status().isOk()))
        .path("detailed_prompt").asText()).isEqualTo("Evaluá la autonomía con estas anclas");
    assertThat(jdbc.queryForObject("select coalesce(detailed_prompt, user_prompt) from llm.rubric_version_v2"
        + " where id = ?", String.class, version)).isEqualTo("Evaluá la autonomía con estas anclas");
    mvc.perform(asHumanTeacher(put(path), course).content("{\"detailed_prompt\":\" \"}"))
        .andExpect(status().isUnprocessableEntity());

    jdbc.update("update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?", version);
    mvc.perform(asHumanTeacher(put(path), course).content("{\"detailed_prompt\":\"otro\"}"))
        .andExpect(status().isConflict());
    assertThatThrownBy(() -> jdbc.update("update llm.rubric_version_v2 set detailed_prompt = 'x' where id = ?",
        version)).isInstanceOf(DataAccessException.class);
  }

  @Test
  void aRubricOfAnotherCourseIsNotFound() throws Exception {
    UUID course = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    UUID version = draftRubric(other);

    mvc.perform(asHumanTeacher(put("/api/llm/courses/" + course + "/rubrics/" + version + "/detailed-prompt"), course)
        .content("{\"detailed_prompt\":\"x\"}")).andExpect(status().isNotFound());
  }
}
