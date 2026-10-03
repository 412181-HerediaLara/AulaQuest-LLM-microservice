package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * CA5 de la H03: en las seis rutas, un docente de otro curso, un alumno y un borrador inexistente
 * devuelven el mismo 404 con el mismo cuerpo, sin ningún dato del borrador. Y con el servicio de
 * cursos caído, 503.
 */
class GenerationDraftAuthorizationIT extends AbstractGenerationReviewIT {

  private static final String EDIT =
      "{\"statement\":\"¿Enunciado editado con longitud suficiente?\","
          + "\"options\":[\"Uno\",\"Dos\",\"Tres\",\"Cuatro\"],\"correct_option_index\":0}";

  /** Arma una de las seis rutas para un curso-cohorte y un pedido dados. */
  private interface Route {
    MockHttpServletRequestBuilder apply(UUID courseCohortId, String requestId, String questionId);
  }

  private static final List<Route> ROUTES =
      List.of(
          (cohort, requestId, questionId) -> get(draftBaseFor(cohort, requestId)),
          (cohort, requestId, questionId) ->
              patch(draftBaseFor(cohort, requestId) + "/questions/" + questionId).content(EDIT),
          (cohort, requestId, questionId) ->
              put(draftBaseFor(cohort, requestId) + "/questions/" + questionId + "/review")
                  .content("{\"review_status\":\"PENDING\"}"),
          (cohort, requestId, questionId) ->
              post(draftBaseFor(cohort, requestId) + "/questions/" + questionId + "/regeneration"),
          (cohort, requestId, questionId) ->
              post(draftBaseFor(cohort, requestId) + "/approval").content("{}"),
          (cohort, requestId, questionId) -> post(draftBaseFor(cohort, requestId) + "/versions"));

  private String notFoundBody(
      Route route, UUID pathCohort, String requestId, String questionId, UUID actorCohort)
      throws Exception {
    MvcResult result =
        mvc.perform(
                asTeacher(route.apply(pathCohort, requestId, questionId), actorCohort)
                    .header("X-Request-Id", "req-404"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error").value("not_found"))
            .andReturn();
    ObjectNode node = (ObjectNode) json.readTree(result.getResponse().getContentAsString());
    return bodyWithoutTrace(node);
  }

  @Test
  void lasSeisRutasRespondenElMismo404ParaOtroCursoAlumnoEInexistente() throws Exception {
    String requestId = UUID.randomUUID().toString();
    String questionId = UUID.randomUUID().toString();
    String missingRequest = UUID.randomUUID().toString();

    for (Route route : ROUTES) {
      String foreign = notFoundBody(route, COHORT, requestId, questionId, otherCohort());
      String student = notFoundBody(route, STUDENT_COHORT, requestId, questionId, STUDENT_COHORT);
      String missing = notFoundBody(route, COHORT, missingRequest, questionId, COHORT);

      assertThat(foreign).isEqualTo(missing);
      assertThat(student).isEqualTo(missing);
      assertThat(foreign)
          .contains("\"error\":\"not_found\"")
          .doesNotContain("statement", "MULTIPLE_CHOICE", "questions");
    }
  }

  @Test
  void conElServicioDeCursosCaidoResponde503() throws Exception {
    mvc.perform(
            asTeacher(get(draftBaseFor(DOWN_COHORT, UUID.randomUUID().toString())), DOWN_COHORT))
        .andExpect(status().isServiceUnavailable());
  }
}
