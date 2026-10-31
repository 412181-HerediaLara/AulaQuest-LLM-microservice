package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** US #4424 de punta a punta: el alumno apela, el docente revisa y corrige (Postgres real). */
class EvaluationAppealCorrectionIT extends AbstractIntegrationIT {
  private static final String SEEDED_RUBRIC = "10000000-0000-0000-0000-000000000002";
  private static final String PROMPT = "PROMPT-INTERNO-NO-DEBE-SALIR";

  private final UUID course = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();

  @Test
  void theLearnerAppealsOnceAndSeesItOpenForTheTeacher() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());

    JsonNode appeal = body(mvc.perform(learner(learner, appealOf(attempt, "No coincide con lo hablado")))
        .andExpect(status().isCreated()));
    mvc.perform(learner(learner, appealOf(attempt, "otra vez"))).andExpect(status().isConflict());
    JsonNode listing = body(mvc.perform(teacher(appeals(course).param("status", "OPEN")))
        .andExpect(status().isOk()));

    assertThat(appeal.get("status").asText()).isEqualTo("OPEN");
    assertThat(appeal.get("attempt_id").asText()).isEqualTo(attempt.toString());
    assertThat(appeal.has("learner_id")).isFalse();
    assertThat(listing.get("total").asInt()).isEqualTo(1);
    JsonNode item = listing.get("items").get(0);
    assertThat(item.get("learner_id").asText()).isEqualTo(learner.toString());
    assertThat(item.get("reason").asText()).isEqualTo("No coincide con lo hablado");
    assertThat(item.get("original_score").asInt()).isEqualTo(70);
    assertThat(count("evaluation_appeals")).isEqualTo(1);
  }

  @Test
  void withoutTheLearnerCodesInUsersTheLearnerNeitherReadsNorAppeals() throws Exception {
    UUID withoutPack = UUID.randomUUID();
    org.mockito.Mockito.when(permissions.load(withoutPack)).thenReturn(
        new ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot(
            withoutPack, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, 1L, java.util.Set.of()));
    UUID attempt = published(course, withoutPack, 70, Instant.now());

    mvc.perform(learner(withoutPack, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isForbidden());
    mvc.perform(learner(withoutPack, appealOf(attempt, "no coincide"))).andExpect(status().isForbidden());

    assertThat(count("evaluation_appeals")).isZero();
  }

  @Test
  void aBlankReasonIsA400AndAForeignOrMissingAttemptIsTheSame404() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());

    mvc.perform(learner(learner, appealOf(attempt, "  "))).andExpect(status().isBadRequest());
    JsonNode foreign = body(mvc.perform(learner(UUID.randomUUID(), appealOf(attempt, "mío")))
        .andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(learner(learner, appealOf(UUID.randomUUID(), "mío")))
        .andExpect(status().isNotFound()));

    assertThat(foreign.get("detail").asText()).isEqualTo(missing.get("detail").asText());
    assertThat(count("evaluation_appeals")).isZero();
  }

  @Test
  void theAppealWindowCountsFromThePublication() throws Exception {
    UUID old = published(course, learner, 70, Instant.now().minus(15, ChronoUnit.DAYS));
    UUID recent = published(course, learner, 70, Instant.now().minus(13, ChronoUnit.DAYS));

    mvc.perform(learner(learner, appealOf(old, "tarde"))).andExpect(status().isUnprocessableEntity());
    mvc.perform(learner(learner, appealOf(recent, "a tiempo"))).andExpect(status().isCreated());
  }

  @Test
  void theAppealNeedsItsOwnScopeAndTheDelegatedLearner() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());

    mvc.perform(appealOf(attempt, "x")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "practice-service")
            .header("X-Service-Scopes", "llm.evaluation.read")
            .header("X-Delegated-User", learner.toString()))
        .andExpect(status().isUnauthorized());
    mvc.perform(appealOf(attempt, "x")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "practice-service")
            .header("X-Service-Scopes", "llm.evaluation.appeal"))
        .andExpect(status().isForbidden());
    assertThat(count("evaluation_appeals")).isZero();
  }

  @Test
  void correctingAnAppealAddsARecordKeepsTheOriginalAndUpdatesTheViews() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());
    mvc.perform(learner(learner, appealOf(attempt, "no coincide"))).andExpect(status().isCreated());
    Map<String, Object> before = jdbc.queryForMap("SELECT * FROM llm.published_evaluations WHERE attempt_id = ?", attempt);

    JsonNode correction = body(mvc.perform(teacher(correct(course, attempt,
            corrected("APPEAL", 90, 95, 85, "  El alumno tenía razón  "))))
        .andExpect(status().isCreated()));

    assertThat(correction.get("previous_score").asInt()).isEqualTo(70);
    assertThat(correction.get("new_score").asInt()).isEqualTo(90);
    assertThat(correction.get("previous_dimensions").get("clarity").asInt()).isEqualTo(70);
    assertThat(correction.get("new_dimensions").get("clarity").asInt()).isEqualTo(95);
    assertThat(correction.get("reason").asText()).isEqualTo("El alumno tenía razón");
    assertThat(correction.get("teacher_id").asText()).isEqualTo(TEACHER.toString());
    assertThat(jdbc.queryForMap("SELECT * FROM llm.published_evaluations WHERE attempt_id = ?", attempt))
        .isEqualTo(before);
    assertThat(jdbc.queryForObject(
            "SELECT d.score FROM llm.published_evaluation_dimensions d JOIN llm.published_evaluations p"
                + " ON p.id = d.evaluation_id WHERE p.attempt_id = ? AND dimension_key = 'clarity'",
            Integer.class, attempt)).isEqualTo(70);
    JsonNode detail = body(mvc.perform(teacher(get("/api/llm/courses/{c}/attempts/{a}/evaluation", course, attempt)))
        .andExpect(status().isOk()));
    assertThat(detail.get("score").asInt()).isEqualTo(70);
    assertThat(detail.get("corrections")).hasSize(1);
    assertThat(detail.get("corrections").get(0).get("new_score").asInt()).isEqualTo(90);
    JsonNode view = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isOk()));
    assertThat(view.get("score").asInt()).isEqualTo(70);
    assertThat(view.get("current_score").asInt()).isEqualTo(90);
    assertThat(view.toString()).doesNotContain(PROMPT).doesNotContain("El alumno tenía razón");
    assertThat(statusOf(course, "OPEN")).isEmpty();
    assertThat(statusOf(course, "RESOLVED")).hasSize(1);
  }

  @Test
  void upholdingAnAppealRejectsItAndLeavesTheScoreAlone() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());
    mvc.perform(learner(learner, appealOf(attempt, "no coincide"))).andExpect(status().isCreated());

    JsonNode kept = body(mvc.perform(teacher(correct(course, attempt,
            Map.of("origin", "APPEAL", "outcome", "UPHELD", "reason", "La nota es correcta"))))
        .andExpect(status().isCreated()));
    JsonNode view = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isOk()));

    assertThat(kept.get("previous_score").asInt()).isEqualTo(70);
    assertThat(kept.get("new_score").asInt()).isEqualTo(70);
    assertThat(view.has("current_score")).isFalse();
    assertThat(statusOf(course, "REJECTED")).hasSize(1);
    assertThat(statusOf(course, "OPEN")).isEmpty();
  }

  @Test
  void anAppealIsResolvedOnlyOnceAndNeedsAnAppeal() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());
    mvc.perform(teacher(correct(course, attempt, corrected("APPEAL", 90, 95, 85, "sin apelación"))))
        .andExpect(status().isConflict());
    mvc.perform(learner(learner, appealOf(attempt, "no coincide"))).andExpect(status().isCreated());
    mvc.perform(teacher(correct(course, attempt, corrected("APPEAL", 90, 95, 85, "primera"))))
        .andExpect(status().isCreated());

    mvc.perform(teacher(correct(course, attempt, corrected("APPEAL", 60, 60, 60, "segunda"))))
        .andExpect(status().isConflict());

    assertThat(count("evaluation_corrections")).isEqualTo(1);
  }

  @Test
  void theTeacherCanCorrectWithoutAnAppealAndTheCorrectionsChain() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());

    mvc.perform(teacher(correct(course, attempt, corrected("AUDIT_SAMPLE", 80, 80, 80, "auditoría"))))
        .andExpect(status().isCreated());
    JsonNode second = body(mvc.perform(teacher(correct(course, attempt,
            corrected("LOW_CONFIDENCE", 65, 60, 70, "baja confianza")))).andExpect(status().isCreated()));

    assertThat(second.get("previous_score").asInt()).isEqualTo(80);
    assertThat(second.get("previous_dimensions").get("clarity").asInt()).isEqualTo(80);
    assertThat(second.has("appeal_id")).isFalse();
    JsonNode view = body(mvc.perform(learner(learner, get("/api/llm/attempts/{a}/evaluation", attempt)))
        .andExpect(status().isOk()));
    assertThat(view.get("current_score").asInt()).isEqualTo(65);
  }

  @Test
  void concurrentCorrectionsChainInsteadOfSharingTheSamePreviousScore() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch go = new CountDownLatch(1);
    // Los pedidos se arman acá: asTeacher reescribe una matrícula compartida entre hilos.
    MockHttpServletRequestBuilder first = teacher(correct(course, attempt,
        corrected("AUDIT_SAMPLE", 80, 80, 80, "concurrente 80")));
    MockHttpServletRequestBuilder second = teacher(correct(course, attempt,
        corrected("AUDIT_SAMPLE", 90, 90, 90, "concurrente 90")));
    List<Callable<Integer>> tasks = List.of(
        () -> concurrentCorrection(go, first), () -> concurrentCorrection(go, second));
    try {
      List<Future<Integer>> results = tasks.stream().map(pool::submit).toList();
      go.countDown();
      for (Future<Integer> result : results) {
        assertThat(result.get()).isEqualTo(201);
      }
    } finally {
      pool.shutdownNow();
    }

    List<Integer> previous = jdbc.queryForList(
        "SELECT previous_score FROM llm.evaluation_corrections WHERE attempt_id = ? ORDER BY created_at",
        Integer.class, attempt);
    List<Integer> next = jdbc.queryForList(
        "SELECT new_score FROM llm.evaluation_corrections WHERE attempt_id = ? ORDER BY created_at",
        Integer.class, attempt);
    assertThat(previous.get(0)).isEqualTo(70);
    assertThat(previous.get(1)).isEqualTo(next.get(0));
  }

  @Test
  void invalidCorrectionsAreA400AndChangeNothing() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());
    List<Map<String, Object>> invalid = List.of(
        corrected("AUDIT_SAMPLE", 90, 95, 85, "   "),
        corrected("AUDIT_SAMPLE", 101, 95, 85, "fuera de rango"),
        corrected("AUDIT_SAMPLE", 70, 70, 70, "no cambia nada"),
        Map.of("origin", "AUDIT_SAMPLE", "outcome", "CORRECTED", "score", 90, "reason", "faltan dimensiones"),
        Map.of("origin", "AUDIT_SAMPLE", "outcome", "UPHELD", "score", 90, "reason", "mantiene con nota"),
        Map.of("origin", "INVENTADO", "outcome", "UPHELD", "reason", "origen desconocido"));

    for (Map<String, Object> request : invalid) {
      mvc.perform(teacher(correct(course, attempt, request))).andExpect(status().isBadRequest());
    }

    assertThat(count("evaluation_corrections")).isZero();
  }

  @Test
  void aNonTeacherGetsTheSame403AndAnotherCourseTheSame404() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());
    UUID otherCourse = UUID.randomUUID();
    Map<String, Object> request = corrected("AUDIT_SAMPLE", 90, 95, 85, "motivo");

    JsonNode existing = body(mvc.perform(asTeacher(correct(otherCourse, attempt, request), course))
        .andExpect(status().isForbidden()));
    JsonNode missing = body(mvc.perform(asTeacher(correct(otherCourse, UUID.randomUUID(), request), course))
        .andExpect(status().isForbidden()));
    mvc.perform(asTeacher(appeals(otherCourse), course)).andExpect(status().isForbidden());
    JsonNode foreign = body(mvc.perform(asTeacher(correct(otherCourse, attempt, request), otherCourse))
        .andExpect(status().isNotFound()));
    JsonNode absent = body(mvc.perform(asTeacher(correct(otherCourse, UUID.randomUUID(), request), otherCourse))
        .andExpect(status().isNotFound()));

    assertThat(existing.get("detail").asText()).isEqualTo(missing.get("detail").asText());
    assertThat(foreign.get("detail").asText()).isEqualTo(absent.get("detail").asText());
    assertThat(count("evaluation_corrections")).isZero();
  }

  @Test
  void appealsAndCorrectionsCannotBeEditedDeletedNorTruncated() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());
    mvc.perform(learner(learner, appealOf(attempt, "no coincide"))).andExpect(status().isCreated());
    mvc.perform(teacher(correct(course, attempt, corrected("APPEAL", 90, 95, 85, "motivo"))))
        .andExpect(status().isCreated());

    for (String sql : List.of(
        "UPDATE llm.evaluation_appeals SET reason = 'otro'",
        "DELETE FROM llm.evaluation_appeals",
        "TRUNCATE llm.evaluation_appeals CASCADE",
        "UPDATE llm.evaluation_corrections SET new_score = 1",
        "DELETE FROM llm.evaluation_corrections",
        "TRUNCATE llm.evaluation_corrections")) {
      assertThatThrownBy(() -> jdbc.update(sql)).as(sql).isInstanceOf(DataAccessException.class);
    }
    assertThat(count("evaluation_appeals")).isEqualTo(1);
    assertThat(count("evaluation_corrections")).isEqualTo(1);
  }

  @Test
  void theDatabaseRejectsAnUpheldCorrectionThatChangesTheScore() {
    UUID attempt = published(course, learner, 70, Instant.now());
    UUID evaluation = jdbc.queryForObject(
        "SELECT id FROM llm.published_evaluations WHERE attempt_id = ?", UUID.class, attempt);

    assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO llm.evaluation_corrections (evaluation_id, attempt_id, course_cohort_id,"
                + " teacher_id, origin, outcome, previous_score, new_score, previous_dimensions,"
                + " new_dimensions, reason) VALUES (?, ?, ?, ?, 'AUDIT_SAMPLE', 'UPHELD', 70, 71,"
                + " '[]'::jsonb, '[]'::jsonb, 'motivo')",
            evaluation, attempt, course, TEACHER))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(
            "INSERT INTO llm.evaluation_corrections (evaluation_id, attempt_id, course_cohort_id,"
                + " teacher_id, origin, outcome, previous_score, new_score, previous_dimensions,"
                + " new_dimensions, reason) VALUES (?, ?, ?, ?, 'AUDIT_SAMPLE', 'CORRECTED', 70, 71,"
                + " '{}'::jsonb, '[]'::jsonb, 'motivo')",
            evaluation, attempt, course, TEACHER))
        .isInstanceOf(DataAccessException.class);
    assertThat(count("evaluation_corrections")).isZero();
  }

  @Test
  void withTheEventDisabledByDefaultACorrectionLeavesNothingInTheOutbox() throws Exception {
    UUID attempt = published(course, learner, 70, Instant.now());

    mvc.perform(teacher(correct(course, attempt, corrected("AUDIT_SAMPLE", 90, 95, 85, "motivo"))))
        .andExpect(status().isCreated());

    assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM llm.event_outbox WHERE event_type = 'SCORE_CORRECTED'"
                + " AND message_key = ?", Integer.class, attempt.toString()))
        .isZero();
  }

  private int concurrentCorrection(CountDownLatch go, MockHttpServletRequestBuilder request)
      throws Exception {
    go.await();
    return mvc.perform(request).andReturn().getResponse().getStatus();
  }

  private List<JsonNode> statusOf(UUID courseId, String status) throws Exception {
    JsonNode page = body(mvc.perform(teacher(appeals(courseId).param("status", status)))
        .andExpect(status().isOk()));
    return page.get("items").findValues("appeal_id");
  }

  private int count(String table) {
    Integer total = jdbc.queryForObject(
        "SELECT count(*) FROM llm." + table + " WHERE course_cohort_id = ?", Integer.class, course);
    return total == null ? 0 : total;
  }

  private static Map<String, Object> corrected(String origin, int score, int clarity, int efficiency, String reason) {
    return Map.of(
        "origin", origin,
        "outcome", "CORRECTED",
        "score", score,
        "dimensions", Map.of("clarity", clarity, "efficiency", efficiency),
        "reason", reason);
  }

  private MockHttpServletRequestBuilder appealOf(UUID attempt, String reason) throws Exception {
    return post("/api/llm/attempts/{a}/appeal", attempt)
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("reason", reason)));
  }

  private MockHttpServletRequestBuilder correct(UUID courseId, UUID attempt, Map<String, Object> request)
      throws Exception {
    return post("/api/llm/courses/{c}/attempts/{a}/evaluation/corrections", courseId, attempt)
        .content(json.writeValueAsString(request));
  }

  private MockHttpServletRequestBuilder appeals(UUID courseId) {
    return get("/api/llm/courses/{c}/appeals", courseId);
  }

  private MockHttpServletRequestBuilder teacher(MockHttpServletRequestBuilder request) {
    return asTeacher(request, course);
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
