package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** US #4996 (tareas #5017, #5019, #5020 y #7804): el servicio de cursos consulta cuántos intentos de un
 * curso siguen sin nota, contra la base real. */
class CoursePendingEvaluationCountIT extends AbstractIntegrationIT {
  private static final String SERVICE = "courses-service";
  private static final String SCOPE = "llm.evaluation.pending.read";

  private final UUID course = UUID.randomUUID();

  @BeforeEach
  void registerCourseOwner() {
    owned(course);
  }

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
  void aCallerWithoutTheScopeOrThatIsNotTheAgreedServiceIsA403() throws Exception {
    mvc.perform(service(count(course), SERVICE, "llm.evaluation.read"))
        .andExpect(status().isForbidden());
    mvc.perform(service(count(course), "practice-service", SCOPE))
        .andExpect(status().isUnauthorized());
    mvc.perform(asTeacher(count(course), course)).andExpect(status().isForbidden());
  }

  /** T11: el conteo es solo de servicio a servicio. El docente ve sus pendientes en
   * {@code GET /pending-evaluations}; el panel no consulta este conteo. */
  @Test
  void aHumanTeacherOfTheCourseIsA403BecauseTheCountIsServiceOnly() throws Exception {
    deferred(course, "DEFERRED", OffsetDateTime.now(ZoneOffset.UTC));

    mvc.perform(asHumanTeacher(count(course), course)).andExpect(status().isUnauthorized());
    mvc.perform(asHumanTeacher(get("/api/llm/courses/{c}/pending-evaluations", course), course))
        .andExpect(status().isOk());
  }

  private int pending(UUID courseId) throws Exception {
    return body(mvc.perform(asCourses(count(courseId))).andExpect(status().isOk()))
        .get("pending_count")
        .asInt();
  }

  /** #7804: una fila de calibración en RUNNING cuenta porque el intento sigue sin nota. Hoy el
   * worker solo la marca RUNNING y nunca la termina; cuando exista el cierre va a pasar a
   * COMPLETED o FAILED, que no cuentan (ver el caso de los estados finales, más abajo). */
  @Test
  void calibrationQueuedAndRunningAttemptsAreCountedWithDeferredAttempts() throws Exception {
    OffsetDateTime oldest = OffsetDateTime.parse("2026-09-30T12:00:00Z");
    deferred(course, "DEFERRED", oldest.plusDays(2));
    calibrationPending(course, UUID.randomUUID(), "QUEUED", oldest);
    calibrationPending(course, UUID.randomUUID(), "RUNNING", oldest.plusDays(1));

    JsonNode result = body(mvc.perform(asCourses(count(course))).andExpect(status().isOk()));

    assertThat(result.get("pending_count").asInt()).isEqualTo(3);
    assertThat(OffsetDateTime.parse(result.get("oldest_pending_at").asText()).toInstant())
        .isEqualTo(oldest.toInstant());
    assertThat(result.fieldNames()).toIterable()
        .containsExactlyInAnyOrder("course_cohort_id", "pending_count", "oldest_pending_at");
  }

  @Test
  void anAttemptPresentInBothQueuesCountsOnceUsingItsOldestPendingDate() throws Exception {
    OffsetDateTime oldest = OffsetDateTime.parse("2026-09-30T12:00:00Z");
    UUID attempt = deferred(course, "RUNNING", oldest.plusDays(1));
    calibrationPending(course, attempt, "QUEUED", oldest);

    JsonNode result = body(mvc.perform(asCourses(count(course))).andExpect(status().isOk()));

    assertThat(result.get("pending_count").asInt()).isEqualTo(1);
    assertThat(OffsetDateTime.parse(result.get("oldest_pending_at").asText()).toInstant())
        .isEqualTo(oldest.toInstant());
  }

  @Test
  void calibrationAttemptsAreIsolatedByTheAssignedCourse() throws Exception {
    UUID other = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    calibrationPending(course, UUID.randomUUID(), "QUEUED", now);
    calibrationPending(other, UUID.randomUUID(), "QUEUED", now);
    calibrationPending(other, UUID.randomUUID(), "RUNNING", now);

    assertThat(pending(course)).isEqualTo(1);
    assertThat(pending(other)).isEqualTo(2);
  }

  /** Los dos estados en que el worker va a dejar una fila al cerrarla. Hoy ninguno se alcanza:
   * el worker todavía no evalúa ni completa las filas de la cola de calibración. */
  @Test
  void completedAndFailedCalibrationRowsDoNotCountOrProvideAnOldestDate() throws Exception {
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    calibrationPending(course, UUID.randomUUID(), "COMPLETED", now);
    calibrationPending(course, UUID.randomUUID(), "FAILED", now);

    JsonNode result = body(mvc.perform(asCourses(count(course))).andExpect(status().isOk()));

    assertThat(result.get("pending_count").asInt()).isZero();
    assertThat(result.has("oldest_pending_at")).isFalse();
  }

  @Test
  void publishingAScoreExcludesTheAttemptFromBothQueuesWithoutChangingTheirRows() throws Exception {
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    UUID attempt = deferred(course, "DEFERRED", now);
    calibrationPending(course, attempt, "RUNNING", now);
    assertThat(pending(course)).isEqualTo(1);

    publish(course, attempt);

    assertThat(pending(course)).isZero();
    assertThat(jdbc.queryForObject(
            "select state::text from llm.pending_evaluations where attempt_id = ?",
            String.class, attempt))
        .isEqualTo("RUNNING");
    assertThat(jdbc.queryForObject(
            "select state from llm.deferred_evaluations where attempt_id = ?",
            String.class, attempt))
        .isEqualTo("DEFERRED");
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
    owned(courseId);
    UUID attempt = UUID.randomUUID();
    boolean open = "DEFERRED".equals(state) || "RUNNING".equals(state);
    jdbc.update(
        "INSERT INTO llm.deferred_evaluations (attempt_id, course_cohort_id, learner_id,"
            + " transcript, retry_count, state, last_reason, created_at, organization_id)"
            + " VALUES (?, ?, ?, ?::jsonb, 1, ?, 'MODEL_UNAVAILABLE', ?,"
            + " 'a0000000-0000-4000-8000-000000000001'::uuid)",
        attempt, courseId, UUID.randomUUID(), open ? "[]" : null, state, createdAt);
    return attempt;
  }

  /** Registers the owner the course gate reads for every addressed course. */
  private void owned(UUID courseId) {
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
        + " on conflict do nothing", courseId, TestOrganization.ID);
  }

  private void publish(UUID courseId, UUID attempt) {
    jdbc.update(
        "INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
            + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version,"
            + " policy_version, evaluated_content_hash, score, confidence, effective_prompt,"
            + " request_id, traceparent, organization_id) VALUES (?, ?, ?, ?,"
            + " '10000000-0000-0000-0000-000000000002'::uuid, 'MODULAR_CUSTOM', 'fake',"
            + " 'fake-evaluator-v1', 'p-1', 'pol-1', ?, 80, 0.90, 'prompt', 'req-1', 'tp-1',"
            + " 'a0000000-0000-4000-8000-000000000001'::uuid)",
        UUID.randomUUID(), attempt, courseId, UUID.randomUUID(), "a".repeat(64));
  }

  private void calibrationPending(
      UUID courseId, UUID attempt, String state, OffsetDateTime queuedAt) {
    UUID challenge = UUID.randomUUID();
    UUID run = calibrationAssignment(courseId, challenge);
    OffsetDateTime started = "RUNNING".equals(state) ? queuedAt.plusSeconds(1) : null;
    boolean finished = "COMPLETED".equals(state) || "FAILED".equals(state);
    jdbc.update(
        "insert into llm.pending_evaluations (attempt_id, assignment_challenge_id,"
            + " calibration_run_id, idempotency_key, state, queued_at, started_at, completed_at)"
            + " values (?, ?, ?, ?, ?::llm.evaluation_state, ?, ?, ?)",
        attempt, challenge, run, UUID.randomUUID(), state, queuedAt,
        started, finished ? queuedAt.plusSeconds(2) : null);
  }

  private UUID calibrationAssignment(UUID courseId, UUID challenge) {
    UUID family = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        family, "pending-count-" + family, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state,"
            + " created_by_user_id, published_at) values (?, ?, 1, 'PUBLISHED', ?, now())",
        golden, family, TEACHER);
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at) values (?, ?, '10000000-0000-0000-0000-000000000002'::uuid,"
            + " ?, ?, 'FAILED', 'MANUAL', ?, now())",
        run, courseId, golden, fakeDeployment("evaluator"), TEACHER);
    jdbc.update(
        "insert into llm.challenge_calibration_assignments"
            + " (challenge_id, course_id, calibration_run_id) values (?, ?, ?)",
        challenge, courseId, run);
    return run;
  }
}
