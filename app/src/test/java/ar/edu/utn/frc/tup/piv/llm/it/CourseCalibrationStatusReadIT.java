package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Issue #158: Cursos consulta como servicio el estado de calibración de una cohorte antes de
 * habilitar IA, sin docente delegado. Solo lee: crear corridas sigue siendo del docente. */
class CourseCalibrationStatusReadIT extends AbstractIntegrationIT {
  private static final String SERVICE = "courses-service";
  private static final String SCOPE = "llm.calibration.read";

  private final UUID course = UUID.randomUUID();

  @Test
  void coursesReadsTheActiveCalibrationWithoutADelegatedTeacher() throws Exception {
    mvc.perform(asCourses(get("/api/llm/courses/{c}/active-calibration", course)))
        .andExpect(status().isNotFound());
  }

  @Test
  void coursesReadsTheRunsAndTheChallengeAssignmentsOfTheCohort() throws Exception {
    JsonNode runs = body(mvc.perform(asCourses(get("/api/llm/courses/{c}/calibrations", course)))
        .andExpect(status().isOk()));
    JsonNode assignments = body(
        mvc.perform(asCourses(get("/api/llm/courses/{c}/challenge-calibration-assignments", course)))
            .andExpect(status().isOk()));

    assertThat(runs.get("items").isArray()).isTrue();
    assertThat(assignments.get("items").isArray()).isTrue();
  }

  @Test
  void aCallerWithoutTheScopeOrThatIsNotCoursesIsA401() throws Exception {
    mvc.perform(service(get("/api/llm/courses/{c}/active-calibration", course), SERVICE,
            "llm.evaluation.read"))
        .andExpect(status().isUnauthorized());
    mvc.perform(service(get("/api/llm/courses/{c}/active-calibration", course), "practice-service",
            SCOPE))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void theReadScopeDoesNotStartACalibrationNorReadOtherCourseData() throws Exception {
    mvc.perform(asCourses(post("/api/llm/courses/{c}/calibrations", course))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"rubric_version_id\":\"" + UUID.randomUUID()
                + "\",\"golden_set_version_id\":\"" + UUID.randomUUID() + "\"}"))
        .andExpect(status().isUnauthorized());
    mvc.perform(asCourses(get("/api/llm/courses/{c}/pending-evaluations", course)))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void anInvalidDelegatedUserIsStillA403() throws Exception {
    mvc.perform(asCourses(get("/api/llm/courses/{c}/calibrations", course))
            .header("X-Delegated-User", "no-es-un-uuid"))
        .andExpect(status().isForbidden());
  }

  private static MockHttpServletRequestBuilder asCourses(MockHttpServletRequestBuilder request) {
    return service(request, SERVICE, SCOPE);
  }

  private static MockHttpServletRequestBuilder service(
      MockHttpServletRequestBuilder request, String serviceId, String scopes) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", serviceId)
        .header("X-Service-Scopes", scopes);
  }
}
