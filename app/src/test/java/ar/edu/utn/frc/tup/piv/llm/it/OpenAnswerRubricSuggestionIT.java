package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

/**
 * L5: el asistente de rúbricas de punta a punta, con la seguridad, la membresía del curso y el AI
 * Gateway reales y el proveedor fake detrás de la función generator. Comprueba que la llamada
 * queda registrada en el dominio y la función generator, y que un curso sin IA no llama a nadie.
 */
@TestPropertySource(properties = {
  "llm.open-answer.enabled=true",
  "llm.open-answer.ai.enabled=true"
})
class OpenAnswerRubricSuggestionIT extends AbstractIntegrationIT {

  private static final UUID COURSE = UUID.fromString("5a7b1c2d-3e4f-4a5b-8c6d-7e8f9a0b1c2d");
  private static final String SUGGESTIONS =
      "/api/llm/v1/courses/" + COURSE + "/open-answer-rubric-suggestions";
  private static final String BODY =
      "{\"question_statement\":\"Explicá qué política sigue una pila.\","
          + "\"grading_instructions\":\"Correcta si dice LIFO.\"}";

  @BeforeEach
  void courseWithAiAndGeneratorModel() {
    when(modes.modeOf(any())).thenReturn(CourseAiMode.AI_ENABLED);
    seedFakeFunctionAssignment("generator", "fake-generator");
    cleanTheCourse();
  }

  @AfterEach
  void leaveTheCourseClean() {
    cleanTheCourse();
  }

  @Test
  void aCourseTeacherGetsARubricAndTheCallCountsAsGenerator() throws Exception {
    mvc.perform(asHumanTeacher(post(SUGGESTIONS), COURSE).content(BODY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.grading_instructions").value(
            "Rúbrica fake: correcta si responde lo que pide el enunciado."))
        .andExpect(jsonPath("$.rationale").value("Explicación fake de la sugerencia."))
        .andExpect(jsonPath("$.model").value("fake-generator"))
        .andExpect(jsonPath("$.prompt_version").value("open-answer-rubric-suggestion-v1"));

    // domain guarda el valor de la atribución; function_key, el nombre de la función.
    assertThat(calls("generator", "GENERATOR")).isEqualTo(1);
    assertThat(calls("open_answer_grader", "OPEN_ANSWER_GRADER")).isZero();
  }

  @Test
  void aCourseWithoutAiAnswersConflictWithoutCallingTheModel() throws Exception {
    when(modes.modeOf(any())).thenReturn(CourseAiMode.NO_AI);

    mvc.perform(asHumanTeacher(post(SUGGESTIONS), COURSE).content(BODY))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("ai_disabled"));

    assertThat(allCalls()).isZero();
  }

  @Test
  void aTeacherOfAnotherCourseIsForbidden() throws Exception {
    mvc.perform(asHumanTeacher(post(SUGGESTIONS), UUID.randomUUID()).content(BODY))
        .andExpect(status().isForbidden());

    assertThat(allCalls()).isZero();
  }

  @Test
  void aStudentIsForbidden() throws Exception {
    // Sin cohortes declaradas: el alumno no está matriculado como docente en ninguna.
    IntegrationIdentityStubState.reset();
    mvc.perform(GatewayHeaders.humanAs(UUID.randomUUID(), "STUDENT").apply(post(SUGGESTIONS))
            .contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isForbidden());

    assertThat(allCalls()).isZero();
  }

  @Test
  void withoutStatementItIsABadRequest() throws Exception {
    mvc.perform(asHumanTeacher(post(SUGGESTIONS), COURSE).content("{\"grading_instructions\":\"x\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.violations[0]").value("question_statement es obligatorio"));

    assertThat(allCalls()).isZero();
  }

  private int calls(String domain, String function) {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ? and domain = ?"
            + " and function_key = ?",
        Integer.class, COURSE, domain, function);
  }

  private int allCalls() {
    return jdbc.queryForObject(
        "select count(*) from llm.ai_call_log where course_cohort_id = ?", Integer.class, COURSE);
  }

  private void cleanTheCourse() {
    jdbc.update("delete from llm.ai_call_log where course_cohort_id = ?", COURSE);
  }
}
