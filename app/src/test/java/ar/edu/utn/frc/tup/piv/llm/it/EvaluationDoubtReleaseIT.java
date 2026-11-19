package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationDoubtReleaseService;
import ar.edu.utn.frc.tup.piv.llm.application.worker.EvaluationDoubtReleaseWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DoubtTeamEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** R3, R4 y R5 del evaluador sostenible de punta a punta contra Postgres real: la nota retenida se
 * resuelve por una de tres salidas, solo una publica {@code SCORE_CALCULATED}, el alumno nunca ve la
 * nota retenida y los demás flujos (apelación, pendientes) respetan la retención. */
class EvaluationDoubtReleaseIT extends AbstractIntegrationIT {
  private static final String SEEDED_RUBRIC = "10000000-0000-0000-0000-000000000002";
  private static final String PROMPT = "PROMPT-INTERNO-NO-DEBE-SALIR";
  /** Muy en el pasado: ordena primero a la duda de este test entre las vencidas de la base compartida. */
  private static final Instant LONG_AGO = Instant.parse("2019-01-01T00:00:00Z");

  @Autowired private EvaluationDoubtPort doubts;
  @Autowired private EvaluationDoubtReleaseService release;
  @Autowired private EvaluationDoubtReleaseWorker worker;
  @MockitoSpyBean private PublishedEvaluationQueryPort publishedEvaluations;
  @Autowired private PlatformTransactionManager transactionManager;

  private final UUID course = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();

  @BeforeEach
  void ownTheCourse() {
    ownCourse(course);
  }

  // ---------------------------------------------------------------- las tres salidas

  @Test
  void confirmingReleasesTheAiScoreOnceAndOnlyThenTheLearnerSeesIt() throws Exception {
    UUID attempt = held(Instant.now().plus(10, ChronoUnit.HOURS));

    JsonNode before = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isOk()));
    JsonNode confirmed = body(mvc.perform(teacher(correct(attempt, upheld("LOW_CONFIDENCE"))))
        .andExpect(status().isCreated()));
    JsonNode after = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isOk()));

    assertThat(before.get("review_state").asText()).isEqualTo("UNDER_REVIEW");
    assertThat(confirmed.get("outcome").asText()).isEqualTo("UPHELD");
    assertThat(after.has("review_state")).isFalse();
    assertThat(after.get("score").asInt()).isEqualTo(72);
    var row = doubtRow(attempt);
    assertThat(row.get("state")).isEqualTo("CONFIRMED");
    assertThat(row.get("resolved_by")).isEqualTo(TEACHER);
    assertThat(row.get("correction_id")).isNull();
    List<JsonNode> published = outbox("SCORE_CALCULATED", attempt);
    assertThat(published).hasSize(1);
    assertThat(published.get(0).get("score").asInt()).isEqualTo(72);
    assertThat(published.get(0).get("dimensions").get("clarity").asInt()).isEqualTo(80);
    assertThat(published.get(0).get("justifications").get("clarity").asText()).isEqualTo("Se entiende");
    assertThat(outbox("SCORE_CORRECTED", attempt)).isEmpty();
    // R3 deja el caso como candidato de la próxima calibración, en la misma transacción.
    assertThat(jdbc.queryForObject("select count(*) from llm.resolved_verification_candidates"
        + " where attempt_id = ?", Integer.class, attempt)).isEqualTo(1);
  }

  @Test
  void correctingReleasesTheTeacherScoreRecomputedFromTheWeightsAndKeepsTheCorrectionId() throws Exception {
    UUID attempt = held(Instant.now().plus(10, ChronoUnit.HOURS));

    // 90 * 60 % + 61 * 40 % = 78,4: el front manda 78 (media ponderada); 79 sería tolerable.
    JsonNode correction = body(mvc.perform(teacher(correct(attempt,
            corrected("LOW_CONFIDENCE", 78, 90, 61, "La IA subestimó la claridad"))))
        .andExpect(status().isCreated()));
    JsonNode view = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isOk()));

    var row = doubtRow(attempt);
    assertThat(row.get("state")).isEqualTo("CORRECTED");
    assertThat(row.get("correction_id").toString()).isEqualTo(correction.get("correction_id").asText());
    assertThat(correction.get("new_score").asInt()).isEqualTo(78);
    List<JsonNode> published = outbox("SCORE_CALCULATED", attempt);
    assertThat(published).hasSize(1);
    assertThat(published.get(0).get("score").asInt()).isEqualTo(78);
    assertThat(published.get(0).get("dimensions").get("clarity").asInt()).isEqualTo(90);
    assertThat(outbox("SCORE_CORRECTED", attempt)).isEmpty();
    assertThat(view.get("score").asInt()).as("la nota original no se pisa").isEqualTo(72);
    assertThat(view.get("current_score").asInt()).isEqualTo(78);
  }

  @Test
  void aTotalThatDisagreesWithTheWeightedMeanIsA400AndTheGradeStaysHeld() throws Exception {
    UUID attempt = held(Instant.now().plus(10, ChronoUnit.HOURS));

    mvc.perform(teacher(correct(attempt, corrected("LOW_CONFIDENCE", 90, 90, 61, "no cierra"))))
        .andExpect(status().isBadRequest());

    assertThat(doubtRow(attempt).get("state")).isEqualTo("UNDER_REVIEW");
    assertThat(count("evaluation_corrections")).isZero();
    assertThat(outbox("SCORE_CALCULATED", attempt)).isEmpty();
  }

  @Test
  void whenTheDeadlinePassesTheWorkerReleasesTheAiScoreAsAutoReleasedAndTheTeacherSeesItUnreviewed()
      throws Exception {
    UUID attempt = held(LONG_AGO);

    drain();

    var row = doubtRow(attempt);
    assertThat(row.get("state")).isEqualTo("AUTO_RELEASED");
    assertThat(row.get("resolved_by")).isNull();
    assertThat(row.get("correction_id")).isNull();
    List<JsonNode> published = outbox("SCORE_CALCULATED", attempt);
    assertThat(published).hasSize(1);
    assertThat(published.get(0).get("score").asInt()).isEqualTo(72);
    JsonNode detail = body(mvc.perform(teacher(get("/api/llm/courses/{c}/attempts/{a}/evaluation", course, attempt)))
        .andExpect(status().isOk()));
    assertThat(detail.get("ai_doubt").get("state").asText()).isEqualTo("AUTO_RELEASED");
    assertThat(count("evaluation_corrections")).isZero();
    JsonNode view = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isOk()));
    assertThat(view.get("score").asInt()).isEqualTo(72);
    assertThat(view.has("review_state")).as("al alumno no se le muestra nada distinto").isFalse();
  }

  // ---------------------------------------------------------------- carrera, reintento, idempotencia

  @Test
  void afterTheDeadlineReleasedItTheTeacherGetsA409AndNothingIsRegistered() throws Exception {
    UUID attempt = held(LONG_AGO);
    drain();

    JsonNode problem = body(mvc.perform(teacher(correct(attempt, upheld("LOW_CONFIDENCE"))))
        .andExpect(status().isConflict()));

    assertThat(problem.toString()).contains("LLM_DOUBT_ALREADY_RELEASED");
    assertThat(count("evaluation_corrections")).isZero();
    assertThat(doubtRow(attempt).get("state")).isEqualTo("AUTO_RELEASED");
    assertThat(outbox("SCORE_CALCULATED", attempt)).hasSize(1);
  }

  @Test
  void aSecondResolutionOrAWorkerPassAfterTheConfirmationPublishesNothingMore() throws Exception {
    UUID attempt = held(LONG_AGO.plusSeconds(60));
    mvc.perform(teacher(correct(attempt, upheld("LOW_CONFIDENCE")))).andExpect(status().isCreated());

    mvc.perform(teacher(correct(attempt, upheld("LOW_CONFIDENCE")))).andExpect(status().isConflict());
    drain();

    assertThat(doubtRow(attempt).get("state")).isEqualTo("CONFIRMED");
    assertThat(outbox("SCORE_CALCULATED", attempt)).hasSize(1);
    assertThat(count("evaluation_corrections")).isEqualTo(1);
  }

  @Test
  void confirmationAndDeadlineRacingHaveExactlyOneWinnerAndOnePublication() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    int confirmedByTheTeacher = 0;
    try {
      for (int round = 0; round < 5; round++) {
        UUID attempt = held(LONG_AGO.plusSeconds(120 + round));
        MockHttpServletRequestBuilder request = teacher(correct(attempt, upheld("LOW_CONFIDENCE")));
        CountDownLatch go = new CountDownLatch(1);
        Future<Integer> teacherStatus = pool.submit(() -> {
          go.await();
          return mvc.perform(request).andReturn().getResponse().getStatus();
        });
        Future<?> worker = pool.submit(() -> {
          go.await();
          drain();
          return null;
        });
        go.countDown();
        int httpStatus = teacherStatus.get();
        worker.get();
        drain();

        assertThat(outbox("SCORE_CALCULATED", attempt)).as("ronda %d", round).hasSize(1);
        String state = String.valueOf(doubtRow(attempt).get("state"));
        if (httpStatus == 201) {
          assertThat(state).isEqualTo("CONFIRMED");
          confirmedByTheTeacher++;
        } else {
          assertThat(httpStatus).isEqualTo(409);
          assertThat(state).isEqualTo("AUTO_RELEASED");
        }
      }
    } finally {
      pool.shutdownNow();
    }
    // Quien perdió la carrera no deja corrección: una por cada confirmación que ganó.
    assertThat(count("evaluation_corrections")).isEqualTo(confirmedByTheTeacher);
  }

  @Test
  void aReleaseThatFailsMidwayLeavesTheDoubtOpenAndTheNextPassPublishesItExactlyOnce() {
    UUID attempt = held(LONG_AGO.minusSeconds(3600));
    var tx = new TransactionTemplate(transactionManager);

    try {
      tx.execute(status -> {
        release.releaseDue(attempt);
        throw new IllegalStateException("el outbox se cayó");
      });
    } catch (IllegalStateException expected) {
      // La transacción se deshizo entera: ni el estado ni el evento quedaron.
    }

    assertThat(doubtRow(attempt).get("state")).isEqualTo("UNDER_REVIEW");
    assertThat(outbox("SCORE_CALCULATED", attempt)).isEmpty();
    drain();
    drain();
    assertThat(doubtRow(attempt).get("state")).isEqualTo("AUTO_RELEASED");
    assertThat(outbox("SCORE_CALCULATED", attempt)).hasSize(1);
  }

  @Test
  void aDoubtThatAlwaysFailsDoesNotStopTheOthersAndIsRetriedOnlyAfterItsBackoff() {
    // La más vieja de todas: con el orden por antigüedad, antes frenaba a las demás en cada pasada.
    UUID poisoned = held(LONG_AGO.minusSeconds(86_400));
    UUID first = held(LONG_AGO.minusSeconds(60));
    UUID second = held(LONG_AGO.minusSeconds(30));
    doThrow(new IllegalStateException("se rompe siempre")).when(publishedEvaluations).findForRelease(poisoned);

    drain();

    assertThat(doubtRow(first).get("state")).isEqualTo("AUTO_RELEASED");
    assertThat(doubtRow(second).get("state")).isEqualTo("AUTO_RELEASED");
    assertThat(outbox("SCORE_CALCULATED", first)).hasSize(1);
    assertThat(outbox("SCORE_CALCULATED", second)).hasSize(1);
    assertThat(doubtRow(poisoned).get("state")).as("la que falla sigue abierta, sin evento").isEqualTo("UNDER_REVIEW");
    assertThat(outbox("SCORE_CALCULATED", poisoned)).isEmpty();
    verify(publishedEvaluations, times(1)).findForRelease(poisoned);

    drain();

    verify(publishedEvaluations, times(1)).findForRelease(poisoned);
  }

  @Test
  void onceTheCauseIsFixedTheDoubtThatFailedIsReleasedExactlyOnce() {
    UUID attempt = held(LONG_AGO.minusSeconds(86_400));
    doThrow(new IllegalStateException("transitorio")).when(publishedEvaluations).findForRelease(attempt);
    drain();
    assertThat(doubtRow(attempt).get("state")).isEqualTo("UNDER_REVIEW");
    org.mockito.Mockito.reset(publishedEvaluations);

    // Sin esperar el backoff, el reintento manual (otra réplica, por ejemplo) la libera una sola vez.
    assertThat(release.releaseDue(attempt)).isTrue();
    assertThat(release.releaseDue(attempt)).isFalse();

    assertThat(doubtRow(attempt).get("state")).isEqualTo("AUTO_RELEASED");
    assertThat(outbox("SCORE_CALCULATED", attempt)).hasSize(1);
  }

  // ---------------------------------------------------------------- lectura docente (R4)

  @Test
  void theTeacherListsTheHeldGradesWithRepetitionsAndTheLearnerOfOtherCoursesDoesNotLeak() throws Exception {
    UUID held = held(Instant.now().plus(10, ChronoUnit.HOURS));
    published(course, learner, 55, Instant.now());
    UUID elsewhere = UUID.randomUUID();
    ownCourse(elsewhere);
    published(elsewhere, learner, 55, Instant.now());

    JsonNode page = body(mvc.perform(teacher(get("/api/llm/courses/{c}/evaluations", course)
            .param("doubt", "UNDER_REVIEW")))
        .andExpect(status().isOk()));
    JsonNode unfiltered = body(mvc.perform(teacher(get("/api/llm/courses/{c}/evaluations", course)))
        .andExpect(status().isOk()));

    assertThat(page.get("total").asInt()).isEqualTo(1);
    JsonNode item = page.get("items").get(0);
    assertThat(item.get("attempt_id").asText()).isEqualTo(held.toString());
    assertThat(item.get("score").asInt()).as("el docente sí ve la nota retenida").isEqualTo(72);
    JsonNode doubt = item.get("ai_doubt");
    assertThat(doubt.get("state").asText()).isEqualTo("UNDER_REVIEW");
    assertThat(doubt.get("repetitions")).hasSize(2);
    assertThat(doubt.get("repetitions").get(1).get("dimensions").get("clarity").asInt()).isEqualTo(85);
    assertThat(doubt.get("disagreeing_dimensions").get(0).asText()).isEqualTo("clarity");
    assertThat(doubt.get("review_due_at").asText()).endsWith("Z");
    assertThat(doubt.has("team")).as("sin equipo el campo se omite").isFalse();
    assertThat(unfiltered.get("total").asInt()).isEqualTo(2);
    assertThat(unfiltered.get("items").findValues("ai_doubt")).hasSize(1);
    mvc.perform(teacher(get("/api/llm/courses/{c}/evaluations", course).param("doubt", "NOPE")))
        .andExpect(status().isBadRequest());
  }

  @Test
  void theTeamVerdictSavedByTheEvaluatorIsReturnedPerDimensionInTheShapeTheFrontReads() throws Exception {
    // La evidencia viaja por el mismo camino que usa el evaluador de intentos: dominio tipado, V304 y lectura.
    var team = new DoubtTeamEvidence(Map.of("clarity", new DoubtTeamEvidence.Dimension(
        new DoubtTeamEvidence.Side("high", 80, "x"), new DoubtTeamEvidence.Side("medium", 60, "y"),
        new DoubtTeamEvidence.Arbiter("DOUBT", null, "z"))));
    UUID attempt = held(Instant.now().plus(10, ChronoUnit.HOURS), team);

    JsonNode detail = body(mvc.perform(teacher(
            get("/api/llm/courses/{c}/attempts/{a}/evaluation", course, attempt)))
        .andExpect(status().isOk()));

    JsonNode clarity = detail.get("ai_doubt").get("team").get("clarity");
    assertThat(clarity.get("a").get("level").asText()).isEqualTo("high");
    assertThat(clarity.get("b").get("score").asInt()).isEqualTo(60);
    assertThat(clarity.get("b").get("quote").asText()).isEqualTo("y");
    assertThat(clarity.get("arbiter").get("decision").asText()).isEqualTo("DOUBT");
  }

  // ---------------------------------------------------------------- seguridad: el alumno

  @Test
  void theLearnerNeverSeesAHeldGradeNorAnotherLearnerAHeldAttempt() throws Exception {
    UUID attempt = held(Instant.now().plus(10, ChronoUnit.HOURS));

    JsonNode own = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isOk()));
    JsonNode foreign = body(mvc.perform(learner(UUID.randomUUID(), get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", UUID.randomUUID())))
        .andExpect(status().isNotFound()));

    assertThat(own.fieldNames()).toIterable()
        .containsExactlyInAnyOrder("attempt_id", "course_cohort_id", "review_state");
    assertThat(own.toString()).doesNotContain(PROMPT).doesNotContain("Se entiende");
    assertThat(foreign.get("detail").asText()).isEqualTo(missing.get("detail").asText());
  }

  // ---------------------------------------------------------------- R5

  @Test
  void aHeldGradeCannotBeAppealedAndAReleasedOnesWindowCountsFromItsRelease() throws Exception {
    UUID held = held(Instant.now().plus(10, ChronoUnit.HOURS));
    mvc.perform(learner(learner, appealOf(held))).andExpect(status().isConflict());
    assertThat(count("evaluation_appeals")).isZero();

    // Publicada hace 30 días y retenida hasta hace 2: la ventana de 14 días corre desde la liberación.
    UUID recentlyReleased = released(Instant.now().minus(30, ChronoUnit.DAYS), Instant.now().minus(2, ChronoUnit.DAYS));
    // Liberada hace 20 días: ya venció.
    UUID longReleased = released(Instant.now().minus(40, ChronoUnit.DAYS), Instant.now().minus(20, ChronoUnit.DAYS));

    mvc.perform(learner(learner, appealOf(recentlyReleased))).andExpect(status().isCreated());
    mvc.perform(learner(learner, appealOf(longReleased))).andExpect(status().isUnprocessableEntity());
    assertThat(count("evaluation_appeals")).isEqualTo(1);
  }

  @Test
  void aHeldGradeIsPendingForTheCourseClosureUntilItIsReleased() throws Exception {
    UUID attempt = held(Instant.now().plus(10, ChronoUnit.HOURS));
    released(Instant.now().minus(3, ChronoUnit.DAYS), Instant.now().minus(1, ChronoUnit.DAYS));

    JsonNode whileHeld = body(mvc.perform(asCourses(pendingCount()))
        .andExpect(status().isOk()));
    mvc.perform(teacher(correct(attempt, upheld("LOW_CONFIDENCE")))).andExpect(status().isCreated());
    JsonNode afterRelease = body(mvc.perform(asCourses(pendingCount()))
        .andExpect(status().isOk()));

    assertThat(whileHeld.get("pending_count").asInt()).isEqualTo(1);
    assertThat(whileHeld.has("oldest_pending_at")).isTrue();
    assertThat(afterRelease.get("pending_count").asInt()).isZero();
  }

  // ---------------------------------------------------------------- otros orígenes sobre una nota retenida

  @Test
  void anAuditOrAppealCorrectionOnAHeldGradeIsA409AndOnlyLowConfidenceResolvesIt() throws Exception {
    UUID attempt = held(Instant.now().plus(10, ChronoUnit.HOURS));

    JsonNode audit = body(mvc.perform(teacher(correct(attempt, corrected("AUDIT_SAMPLE", 80, 80, 80, "auditoría"))))
        .andExpect(status().isConflict()));
    mvc.perform(teacher(correct(attempt, upheld("APPEAL")))).andExpect(status().isConflict());

    assertThat(audit.toString()).contains("LLM_GRADE_UNDER_REVIEW");
    assertThat(doubtRow(attempt).get("state")).isEqualTo("UNDER_REVIEW");
    assertThat(count("evaluation_corrections")).isZero();
  }

  // ---------------------------------------------------------------- helpers

  private void drain() {
    worker.releaseDue();
  }

  /** Nota retenida: evaluación publicada (72) más una duda abierta con vencimiento dado. */
  private UUID held(Instant dueAt) {
    return held(dueAt, null);
  }

  private UUID held(Instant dueAt, DoubtTeamEvidence team) {
    UUID attempt = published(course, learner, 72, Instant.now().minus(1, ChronoUnit.HOURS));
    doubts.insert(EvaluationDoubt.underReview(
        new EvaluationDoubt.Identity(attempt, evaluationOf(attempt)),
        new EvaluationDoubt.Scope(TestOrganization.ID, course, null, null),
        new EvaluationDoubt.Evidence(
            List.of(
                new EvaluationDoubt.Repetition(40, Map.of("clarity", 30, "efficiency", 55)),
                new EvaluationDoubt.Repetition(80, Map.of("clarity", 85, "efficiency", 60))),
            List.of("clarity"), team),
        new EvaluationDoubt.Timing(Instant.now().minus(1, ChronoUnit.HOURS), dueAt)));
    return attempt;
  }

  /** Nota que se retuvo y ya se liberó por vencimiento en {@code releasedAt}. */
  private UUID released(Instant publishedAt, Instant releasedAt) {
    UUID attempt = published(course, learner, 72, publishedAt);
    var open = EvaluationDoubt.underReview(
        new EvaluationDoubt.Identity(attempt, evaluationOf(attempt)),
        new EvaluationDoubt.Scope(TestOrganization.ID, course, null, null),
        new EvaluationDoubt.Evidence(
            List.of(
                new EvaluationDoubt.Repetition(40, Map.of("clarity", 30)),
                new EvaluationDoubt.Repetition(80, Map.of("clarity", 85))),
            List.of("clarity")),
        new EvaluationDoubt.Timing(publishedAt, releasedAt));
    doubts.insert(open);
    doubts.resolve(open, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(releasedAt, null, null));
    return attempt;
  }

  private Map<String, Object> doubtRow(UUID attempt) {
    return jdbc.queryForMap("select * from llm.evaluation_doubts where attempt_id = ?", attempt);
  }

  private List<JsonNode> outbox(String type, UUID attempt) {
    List<JsonNode> events = new ArrayList<>();
    for (String payload : jdbc.queryForList(
        "select payload::text from llm.event_outbox where event_type = ? and message_key = ?",
        String.class, type, attempt.toString())) {
      try {
        events.add(json.readTree(payload));
      } catch (Exception failure) {
        throw new IllegalStateException(failure);
      }
    }
    return events;
  }

  private UUID evaluationOf(UUID attempt) {
    return jdbc.queryForObject("select id from llm.published_evaluations where attempt_id = ?", UUID.class, attempt);
  }

  private int count(String table) {
    Integer total = jdbc.queryForObject(
        "select count(*) from llm." + table + " where course_cohort_id = ?", Integer.class, course);
    return total == null ? 0 : total;
  }

  private static Map<String, Object> upheld(String origin) {
    return Map.of("origin", origin, "outcome", "UPHELD", "reason", "La nota de la IA es correcta");
  }

  private static Map<String, Object> corrected(String origin, int score, int clarity, int efficiency, String reason) {
    return Map.of(
        "origin", origin,
        "outcome", "CORRECTED",
        "score", score,
        "dimensions", Map.of("clarity", clarity, "efficiency", efficiency),
        "reason", reason);
  }

  private MockHttpServletRequestBuilder correct(UUID attempt, Map<String, Object> request) throws Exception {
    return post("/api/llm/courses/{c}/attempts/{a}/evaluation/corrections", course, attempt)
        .content(json.writeValueAsString(request));
  }

  private MockHttpServletRequestBuilder appealOf(UUID attempt) throws Exception {
    return post("/api/llm/attempts/{a}/appeal", attempt)
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("reason", "No coincide")));
  }

  private MockHttpServletRequestBuilder pendingCount() {
    return get("/api/llm/courses/{c}/pending-evaluations/count", course);
  }

  private MockHttpServletRequestBuilder teacher(MockHttpServletRequestBuilder request) {
    return asTeacher(request, course);
  }

  private static MockHttpServletRequestBuilder asCourses(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "courses-service")
        .header("X-Service-Scopes", "llm.evaluation.pending.read");
  }

  private static MockHttpServletRequestBuilder learner(UUID learnerId, MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service")
        .header("X-Service-Scopes", "llm.evaluation.read llm.evaluation.appeal")
        .header("X-Delegated-User", learnerId.toString());
  }

  private UUID published(UUID courseId, UUID learnerId, int score, Instant createdAt) {
    UUID attempt = UUID.randomUUID();
    UUID evaluation = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
            + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version,"
            + " policy_version, evaluated_content_hash, score, created_at, confidence,"
            + " effective_prompt, request_id, traceparent, organization_id)"
            + " VALUES (?, ?, ?, ?, ?::uuid,"
            + " 'MODULAR_CUSTOM', 'fake', 'fake-evaluator-v1', 'p-1', 'pol-1', ?, ?, ?, 0.9, ?,"
            + " 'req-1', ?, 'a0000000-0000-4000-8000-000000000001'::uuid)",
        evaluation, attempt, courseId, learnerId, SEEDED_RUBRIC, "a".repeat(64), score,
        Timestamp.from(createdAt), PROMPT, "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    jdbc.update(
        "INSERT INTO llm.published_evaluation_dimensions (evaluation_id, dimension_key, label,"
            + " weight, display_order, score) VALUES (?, 'clarity', 'Claridad', 60, 1, 80),"
            + " (?, 'efficiency', 'Eficiencia', 40, 2, 60)",
        evaluation, evaluation);
    jdbc.update(
        "INSERT INTO llm.published_evaluation_justifications (evaluation_id, dimension_key, justification)"
            + " VALUES (?, 'clarity', 'Se entiende'), (?, 'efficiency', 'Falta medir')",
        evaluation, evaluation);
    jdbc.update(
        "INSERT INTO llm.published_evaluation_transcripts (evaluation_id, transcript)"
            + " VALUES (?, '[{\"role\":\"STUDENT\",\"content\":\"hola\"}]'::jsonb)",
        evaluation);
    return attempt;
  }
}
