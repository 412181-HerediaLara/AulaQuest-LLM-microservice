package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** US #4996 (tareas #5017, #5019 y #5020): el servicio de cursos consulta cuántos intentos de un
 * curso siguen sin nota, contra la base real. */
class CoursePendingEvaluationCountIT extends AbstractIntegrationIT {
  private static final String SERVICE = "courses-service";
  private static final String SCOPE = "llm.evaluation.pending.read";

  private final UUID course = UUID.randomUUID();

  @Test
  void aCourseWithAttemptsWithoutAScoreCannotBeClosedYet() throws Exception {
    OffsetDateTime oldest = OffsetDateTime.of(2026, 10, 1, 12, 0, 0, 0, ZoneOffset.UTC);
    deferred(course, "DEFERRED", OffsetDateTime.now(ZoneOffset.UTC));
    deferred(course, "RUNNING", oldest);
    deferred(course, "RETRY_EXHAUSTED", OffsetDateTime.now(ZoneOffset.UTC));

    JsonNode count = body(mvc.perform(asCourses(count(course))).andExpect(status().isOk()));

    assertThat(count.get("course_cohort_id").asText()).isEqualTo(course.toString());
    assertThat(count.get("pending_count").asInt()).isEqualTo(3);
    assertThat(OffsetDateTime.parse(count.get("oldest_pending_at").asText()).toInstant())
        .isEqualTo(oldest.toInstant());
    assertThat(count.fieldNames()).toIterable()
        .containsExactlyInAnyOrder("course_cohort_id", "pending_count", "oldest_pending_at");
  }

  @Test
  void aCourseWithNothingPendingAnswersZeroWithoutADate() throws Exception {
    JsonNode count = body(mvc.perform(asCourses(count(course))).andExpect(status().isOk()));

    assertThat(count.get("pending_count").asInt()).isZero();
    assertThat(count.has("oldest_pending_at")).isFalse();
  }

  @Test
  void anAttemptThatAlreadyHasAScoreDoesNotBlockTheCourse() throws Exception {
    deferred(course, "COMPLETED", OffsetDateTime.now(ZoneOffset.UTC));
    UUID scoredLater = deferred(course, "DEFERRED", OffsetDateTime.now(ZoneOffset.UTC));
    publish(course, scoredLater);

    JsonNode count = body(mvc.perform(asCourses(count(course))).andExpect(status().isOk()));

    assertThat(count.get("pending_count").asInt()).isZero();
  }

  /** El bloqueo se levanta solo: no hay nada que desbloquear a mano. */
  @Test
  void theBlockLiftsByItselfWhenTheScoresArePublished() throws Exception {
    UUID first = deferred(course, "DEFERRED", OffsetDateTime.now(ZoneOffset.UTC));
    UUID second = deferred(course, "RETRY_EXHAUSTED", OffsetDateTime.now(ZoneOffset.UTC));
    assertThat(pending(course)).isEqualTo(2);

    publish(course, first);
    assertThat(pending(course)).isEqualTo(1);
    publish(course, second);

    assertThat(pending(course)).isZero();
  }

  @Test
  void onlyTheAttemptsOfTheRequestedCourseAreCounted() throws Exception {
    UUID other = UUID.randomUUID();
    deferred(course, "DEFERRED", OffsetDateTime.now(ZoneOffset.UTC));
    deferred(other, "DEFERRED", OffsetDateTime.now(ZoneOffset.UTC));
    deferred(other, "RUNNING", OffsetDateTime.now(ZoneOffset.UTC));

    assertThat(pending(course)).isEqualTo(1);
    assertThat(pending(other)).isEqualTo(2);
  }

  /** El número del bloqueo y lo que el docente ve en su listado salen del mismo criterio. */
  @Test
  void theCountMatchesTheAttemptsWithoutAScoreInTheTeacherListing() throws Exception {
    deferred(course, "DEFERRED", OffsetDateTime.now(ZoneOffset.UTC));
    deferred(course, "RETRY_EXHAUSTED", OffsetDateTime.now(ZoneOffset.UTC));
    deferred(course, "COMPLETED", OffsetDateTime.now(ZoneOffset.UTC));
    publish(course, UUID.randomUUID());

    int withoutScore = 0;
    for (String state : new String[] {"DEFERRED", "RUNNING", "RETRY_EXHAUSTED"}) {
      withoutScore +=
          body(mvc.perform(
                      asTeacher(get("/api/llm/courses/{c}/evaluations", course), course)
                          .param("state", state))
                  .andExpect(status().isOk()))
              .get("total")
              .asInt();
    }

    assertThat(pending(course)).isEqualTo(withoutScore).isEqualTo(2);
  }

  @Test
  void aDelegatedUserIsOptionalButAnInvalidOneIsA403() throws Exception {
    mvc.perform(asCourses(count(course)).header("X-Delegated-User", UUID.randomUUID().toString()))
        .andExpect(status().isOk());
    mvc.perform(asCourses(count(course)).header("X-Delegated-User", "no-es-un-uuid"))
        .andExpect(status().isForbidden());
  }

  @Test
  void aCallerWithoutTheScopeOrThatIsNotTheAgreedServiceIsA401() throws Exception {
    mvc.perform(service(count(course), SERVICE, "llm.evaluation.read"))
        .andExpect(status().isUnauthorized());
    mvc.perform(service(count(course), "practice-service", SCOPE))
        .andExpect(status().isUnauthorized());
    mvc.perform(asTeacher(count(course), course)).andExpect(status().isUnauthorized());
  }

  private int pending(UUID courseId) throws Exception {
    return body(mvc.perform(asCourses(count(courseId))).andExpect(status().isOk()))
        .get("pending_count")
        .asInt();
  }

  private static MockHttpServletRequestBuilder count(UUID courseId) {
    return get("/api/llm/courses/{c}/pending-evaluations/count", courseId);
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

  private UUID deferred(UUID courseId, String state, OffsetDateTime createdAt) {
    UUID attempt = UUID.randomUUID();
    boolean open = "DEFERRED".equals(state) || "RUNNING".equals(state);
    jdbc.update(
        "INSERT INTO llm.deferred_evaluations (attempt_id, course_cohort_id, learner_id,"
            + " transcript, retry_count, state, last_reason, created_at)"
            + " VALUES (?, ?, ?, ?::jsonb, 1, ?, 'MODEL_UNAVAILABLE', ?)",
        attempt, courseId, UUID.randomUUID(), open ? "[]" : null, state, createdAt);
    return attempt;
  }

  private void publish(UUID courseId, UUID attempt) {
    jdbc.update(
        "INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
            + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version,"
            + " policy_version, evaluated_content_hash, score, confidence, effective_prompt,"
            + " request_id, traceparent) VALUES (?, ?, ?, ?,"
            + " '10000000-0000-0000-0000-000000000002'::uuid, 'MODULAR_CUSTOM', 'fake',"
            + " 'fake-evaluator-v1', 'p-1', 'pol-1', ?, 80, 0.90, 'prompt', 'req-1', 'tp-1')",
        UUID.randomUUID(), attempt, courseId, UUID.randomUUID(), "a".repeat(64));
  }
}
