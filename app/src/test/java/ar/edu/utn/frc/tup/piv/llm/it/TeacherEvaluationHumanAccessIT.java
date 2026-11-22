package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The teacher reads the AI evaluations of their course and corrects them with their own gateway
 * session, not only through the Back Office delegation. A caller that is identified but not allowed
 * gets 403; 401 is kept for a request without identity, because the web app takes a 401 as an
 * expired session and logs the person out.
 */
class TeacherEvaluationHumanAccessIT extends AbstractIntegrationIT {
  private static final String SEEDED_RUBRIC = "10000000-0000-0000-0000-000000000002";
  private static final String UNAUTHENTICATED = "UNAUTHENTICATED";

  private final UUID course = UUID.randomUUID();

  @Test
  void theHumanTeacherOfTheCourseReadsTheDoubtQueueAndTheAttempt() throws Exception {
    UUID attempt = published(course, 80);

    JsonNode queue = body(mvc.perform(asHumanTeacher(list(course), course)).andExpect(status().isOk()));
    JsonNode doubts = body(mvc.perform(asHumanTeacher(list(course).param("doubt", "UNDER_REVIEW"), course))
        .andExpect(status().isOk()));
    JsonNode detail = body(mvc.perform(asHumanTeacher(
            detail(course, attempt).param("page", "0").param("size", "1"), course))
        .andExpect(status().isOk()));
    JsonNode appeals = body(mvc.perform(asHumanTeacher(appeals(course), course)).andExpect(status().isOk()));

    assertThat(queue.get("total").asInt()).isEqualTo(1);
    assertThat(doubts.get("total").asInt()).isZero();
    assertThat(detail.get("score").asInt()).isEqualTo(80);
    assertThat(appeals.get("total").asInt()).isZero();
  }

  @Test
  void theHumanTeacherCorrectsAndTheCorrectionIsSignedWithTheirOwnId() throws Exception {
    UUID attempt = published(course, 70);

    JsonNode correction = body(mvc.perform(asHumanTeacher(correct(course, attempt), course))
        .andExpect(status().isCreated()));

    assertThat(correction.get("teacher_id").asText()).isEqualTo(TEACHER.toString());
    assertThat(correction.get("new_score").asInt()).isEqualTo(90);
  }

  @Test
  void aTeacherOfAnotherCourseGetsA403OnEveryRoute() throws Exception {
    UUID attempt = published(course, 70);
    UUID otherCourse = UUID.randomUUID();

    for (MockHttpServletRequestBuilder request : List.of(
        list(course), detail(course, attempt), appeals(course), correct(course, attempt))) {
      assertForbidden(asHumanTeacher(request, otherCourse));
    }
    assertThat(corrections()).isZero();
  }

  @Test
  void aStudentGetsA403AndIsNotLoggedOut() throws Exception {
    UUID attempt = published(course, 70);
    UUID student = UUID.randomUUID();

    for (MockHttpServletRequestBuilder request : List.of(
        list(course).param("doubt", "UNDER_REVIEW"), detail(course, attempt), appeals(course),
        correct(course, attempt))) {
      assertForbidden(asStudent(request, student));
    }
    assertThat(corrections()).isZero();
  }

  @Test
  void aReadOnlyTeacherReadsButCannotCorrect() throws Exception {
    UUID attempt = published(course, 70);

    mvc.perform(asReadOnlyTeacher(detail(course, attempt))).andExpect(status().isOk());
    assertForbidden(asReadOnlyTeacher(correct(course, attempt)));
    assertThat(corrections()).isZero();
  }

  @Test
  void withoutIdentityEveryRouteIsA401() throws Exception {
    UUID attempt = published(course, 70);

    for (MockHttpServletRequestBuilder request : List.of(
        list(course), detail(course, attempt), appeals(course), correct(course, attempt))) {
      JsonNode problem = body(mvc.perform(request).andExpect(status().isUnauthorized()));
      assertThat(problem.toString()).contains(UNAUTHENTICATED);
    }
  }

  @Test
  void theBackOfficeServiceKeepsItsDelegatedAccess() throws Exception {
    UUID attempt = published(course, 70);

    mvc.perform(asTeacher(list(course), course)).andExpect(status().isOk());
    mvc.perform(asTeacher(detail(course, attempt), course)).andExpect(status().isOk());
    mvc.perform(asTeacher(appeals(course), course)).andExpect(status().isOk());
    mvc.perform(asTeacher(correct(course, attempt), course)).andExpect(status().isCreated());
  }

  @Test
  void aServiceWithoutTheBackOfficeScopeGetsA403NotA401() throws Exception {
    UUID attempt = published(course, 70);

    for (MockHttpServletRequestBuilder request : List.of(
        list(course), detail(course, attempt), appeals(course), correct(course, attempt))) {
      assertForbidden(GatewayHeaders.serviceAs("backoffice-service", "llm.evaluation.read").apply(request)
          .header("X-Organization-Id", TestOrganization.ID.toString())
          .header("X-Delegated-User", TEACHER.toString())
          .contentType(MediaType.APPLICATION_JSON));
    }
    assertThat(corrections()).isZero();
  }

  private void assertForbidden(MockHttpServletRequestBuilder request) throws Exception {
    JsonNode problem = body(mvc.perform(request).andExpect(status().isForbidden()));
    assertThat(problem.toString()).doesNotContain(UNAUTHENTICATED);
  }

  /** A person with the student role; courses-service reports no teacher role for them. */
  private static MockHttpServletRequestBuilder asStudent(MockHttpServletRequestBuilder request, UUID student) {
    IntegrationIdentityStubState.reset();
    return GatewayHeaders.humanAs(student, "STUDENT").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private MockHttpServletRequestBuilder asReadOnlyTeacher(MockHttpServletRequestBuilder request) {
    MockHttpServletRequestBuilder human = asHumanTeacher(request, course);
    CURSOS_SOLO_LECTURA.add(course);
    return human;
  }

  private int corrections() {
    Integer total = jdbc.queryForObject(
        "SELECT count(*) FROM llm.evaluation_corrections WHERE course_cohort_id = ?", Integer.class, course);
    return total == null ? 0 : total;
  }

  private static MockHttpServletRequestBuilder list(UUID courseId) {
    return get("/api/llm/courses/{c}/evaluations", courseId);
  }

  private static MockHttpServletRequestBuilder detail(UUID courseId, UUID attemptId) {
    return get("/api/llm/courses/{c}/attempts/{a}/evaluation", courseId, attemptId);
  }

  private static MockHttpServletRequestBuilder appeals(UUID courseId) {
    return get("/api/llm/courses/{c}/appeals", courseId);
  }

  private MockHttpServletRequestBuilder correct(UUID courseId, UUID attemptId) throws Exception {
    return post("/api/llm/courses/{c}/attempts/{a}/evaluation/corrections", courseId, attemptId)
        .content(json.writeValueAsString(Map.of(
            "origin", "AUDIT_SAMPLE",
            "outcome", "CORRECTED",
            "score", 90,
            "dimensions", Map.of("clarity", 90, "efficiency", 90),
            "reason", "teacher review")));
  }

  private UUID published(UUID courseId, int score) {
    UUID attempt = UUID.randomUUID();
    UUID evaluation = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
            + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version,"
            + " policy_version, evaluated_content_hash, score, confidence, effective_prompt,"
            + " request_id, traceparent, organization_id)"
            + " VALUES (?, ?, ?, ?, ?::uuid, 'MODULAR_CUSTOM', 'fake',"
            + " 'fake-evaluator-v1', 'p-1', 'pol-1', ?, ?, 0.9, 'prompt', 'req-1', ?, ?)",
        evaluation, attempt, courseId, UUID.randomUUID(), SEEDED_RUBRIC, "a".repeat(64), score,
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01", TestOrganization.ID);
    jdbc.update(
        "INSERT INTO llm.published_evaluation_dimensions (evaluation_id, dimension_key, label,"
            + " weight, display_order, score) VALUES (?, 'clarity', 'Claridad', 60, 1, ?),"
            + " (?, 'efficiency', 'Eficiencia', 40, 2, ?)",
        evaluation, score, evaluation, score);
    jdbc.update(
        "INSERT INTO llm.published_evaluation_transcripts (evaluation_id, transcript)"
            + " VALUES (?, '[{\"role\":\"STUDENT\",\"content\":\"hola\"}]'::jsonb)",
        evaluation);
    return attempt;
  }
}
