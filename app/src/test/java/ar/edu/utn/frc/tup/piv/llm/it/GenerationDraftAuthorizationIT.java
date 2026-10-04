package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * CA5 de la H03: en las seis rutas, un docente de otro curso, el mismo docente entrando por su
 * propia ruta con identificadores ajenos, un alumno del curso y un borrador inexistente devuelven
 * el mismo 404 con el mismo cuerpo, sin datos del borrador real, y el borrador no cambia. Con el
 * servicio de cursos caído, 503 en las seis.
 */
class GenerationDraftAuthorizationIT extends AbstractGenerationReviewIT {

  private static final String EDIT =
      "{\"statement\":\"¿Enunciado editado con longitud suficiente?\","
          + "\"options\":[\"Uno\",\"Dos\",\"Tres\",\"Cuatro\"],\"correct_option_index\":0}";
  private static final String SCOPES = "llm.golden-set.manage llm.generator.manage";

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

  /** Identidad de alumno de un curso, con los mismos headers M2M que usa el Gateway. */
  private static MockHttpServletRequestBuilder asStudent(
      MockHttpServletRequestBuilder request, UUID courseCohortId) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "admin-service")
        .header("X-Service-Scopes", SCOPES)
        .header("X-Delegated-User", STUDENT_USER.toString())
        .header("X-Actor-Id", STUDENT_USER.toString())
        .header("X-User-Roles", "STUDENT")
        .header("X-Teacher-Course-Ids", courseCohortId.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private String notFoundBody(
      Route route,
      UUID pathCohort,
      String requestId,
      String questionId,
      Function<MockHttpServletRequestBuilder, MockHttpServletRequestBuilder> actor)
      throws Exception {
    MvcResult result =
        mvc.perform(
                actor
                    .apply(route.apply(pathCohort, requestId, questionId))
                    .header("X-Request-Id", "req-404"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error").value("not_found"))
            .andReturn();
    ObjectNode node = (ObjectNode) json.readTree(result.getResponse().getContentAsString());
    return bodyWithoutTrace(node);
  }

  @Test
  void lasSeisRutasOcultanElBorradorRealIgualQueUnInexistente() throws Exception {
    String requestId = readyWithDraft(BODY_15);
    JsonNode draft = draftOf(requestId);
    String questionId = draft.get("questions").get(0).get("id").asText();

    for (Route route : ROUTES) {
      String foreign =
          notFoundBody(route, COHORT, requestId, questionId, request -> asTeacher(request, otherCohort()));
      String foreignByOwnRoute =
          notFoundBody(
              route, otherCohort(), requestId, questionId, request -> asTeacher(request, otherCohort()));
      String student =
          notFoundBody(route, COHORT, requestId, questionId, request -> asStudent(request, COHORT));
      String missing =
          notFoundBody(
              route,
              COHORT,
              UUID.randomUUID().toString(),
              UUID.randomUUID().toString(),
              request -> asTeacher(request, COHORT));

      assertThat(foreign).isEqualTo(missing);
      assertThat(foreignByOwnRoute).isEqualTo(missing);
      assertThat(student).isEqualTo(missing);
      assertThat(foreign)
          .contains("\"error\":\"not_found\"")
          .doesNotContain("statement", "questions", requestId, questionId);
    }

    assertThat(draftOf(requestId)).isEqualTo(draft);
    Long events =
        jdbc.queryForObject(
            "select count(*) from llm.generation_review_events where course_cohort_id = ?",
            Long.class,
            COHORT);
    assertThat(events).isZero();
  }

  @Test
  void conElServicioDeCursosCaidoResponde503EnLasSeisRutas() throws Exception {
    String requestId = UUID.randomUUID().toString();
    String questionId = UUID.randomUUID().toString();

    for (Route route : ROUTES) {
      mvc.perform(asTeacher(route.apply(DOWN_COHORT, requestId, questionId), DOWN_COHORT))
          .andExpect(status().isServiceUnavailable());
    }
  }
}
