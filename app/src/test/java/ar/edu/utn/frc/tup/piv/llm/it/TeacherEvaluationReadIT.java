package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** US #4998 de punta a punta: el docente lista y consulta las evaluaciones de su curso (Postgres real). */
class TeacherEvaluationReadIT extends AbstractIntegrationIT {
  private static final String SEEDED_RUBRIC = "10000000-0000-0000-0000-000000000002";
  private static final String PROMPT = "PROMPT-INTERNO-NO-DEBE-SALIR";
  private static final List<String> FORBIDDEN =
      List.of("effective_prompt", "effectivePrompt", PROMPT, "anchors", "criteria", "criterion");

  private final UUID course = UUID.randomUUID();

  @Test
  void theTeacherSeesTheDetailOfAPublishedAttemptWithoutInternals() throws Exception {
    UUID attempt = published(course, 80, "0.90", 25);

    JsonNode view = body(mvc.perform(teacher(detail(course, attempt))).andExpect(status().isOk()));

    assertThat(view.get("state").asText()).isEqualTo("PUBLISHED");
    assertThat(view.get("score").asInt()).isEqualTo(80);
    assertThat(view.get("confidence").decimalValue()).isEqualByComparingTo("0.90");
    assertThat(view.get("rubric_version_id").asText()).isEqualTo(SEEDED_RUBRIC);
    assertThat(view.get("rubric_kind").asText()).isEqualTo("MODULAR_CUSTOM");
    assertThat(view.get("prompt_version").asText()).isEqualTo("p-1");
    assertThat(view.get("request_id").asText()).isEqualTo("req-1");
    assertThat(view.get("dimensions")).hasSize(2);
    assertThat(view.get("dimensions").get(0).get("key").asText()).isEqualTo("clarity");
    assertThat(view.get("dimensions").get(0).get("justification").asText()).isEqualTo("Clara");
    assertThat(view.has("retry_count")).isFalse();
    assertNoInternals(view);
  }

  @Test
  void theTranscriptIsPaginated() throws Exception {
    UUID attempt = published(course, 80, "0.90", 25);

    JsonNode first = body(mvc.perform(teacher(detail(course, attempt).param("size", "10")))
        .andExpect(status().isOk())).get("transcript");
    JsonNode last = body(mvc.perform(teacher(detail(course, attempt).param("page", "2").param("size", "10")))
        .andExpect(status().isOk())).get("transcript");
    JsonNode beyond = body(mvc.perform(teacher(detail(course, attempt).param("page", "9").param("size", "10")))
        .andExpect(status().isOk())).get("transcript");

    assertThat(first.get("total").asInt()).isEqualTo(25);
    assertThat(first.get("items")).hasSize(10);
    assertThat(first.get("items").get(0).get("content").asText()).isEqualTo("m0");
    assertThat(last.get("items")).hasSize(5);
    assertThat(last.get("items").get(0).get("content").asText()).isEqualTo("m20");
    assertThat(beyond.get("items")).isEmpty();
    assertThat(beyond.get("total").asInt()).isEqualTo(25);
  }

  @Test
  void invalidTranscriptPagingIsA400() throws Exception {
    UUID attempt = published(course, 80, "0.90", 3);

    for (String[] bad : new String[][] {{"size", "0"}, {"size", "101"}, {"page", "-1"}}) {
      mvc.perform(teacher(detail(course, attempt).param(bad[0], bad[1]))).andExpect(status().isBadRequest());
    }
  }

  @Test
  void aNonTeacherGetsTheSame403WhetherTheAttemptExistsOrNot() throws Exception {
    UUID attempt = published(course, 80, "0.90", 3);
    UUID otherCourse = UUID.randomUUID();

    JsonNode existing = body(mvc.perform(teacher(detail(otherCourse, attempt), otherCourse, course))
        .andExpect(status().isForbidden()));
    JsonNode missing = body(mvc.perform(teacher(detail(otherCourse, UUID.randomUUID()), otherCourse, course))
        .andExpect(status().isForbidden()));

    assertThat(existing.get("detail")).isEqualTo(missing.get("detail"));
  }

  @Test
  void aForeignOrMissingAttemptAnswersTheSame404() throws Exception {
    UUID foreign = published(UUID.randomUUID(), 80, "0.90", 3);

    JsonNode crossCourse = body(mvc.perform(teacher(detail(course, foreign))).andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(teacher(detail(course, UUID.randomUUID())))
        .andExpect(status().isNotFound()));

    assertThat(crossCourse.get("detail")).isEqualTo(missing.get("detail"));
    assertThat(crossCourse.get("title")).isEqualTo(missing.get("title"));
    assertThat(crossCourse.get("status")).isEqualTo(missing.get("status"));
  }

  @Test
  void withoutIdentityTheEndpointsAreUnauthorized() throws Exception {
    mvc.perform(get("/api/llm/courses/{c}/evaluations", course)).andExpect(status().isUnauthorized());
    mvc.perform(detail(course, UUID.randomUUID())).andExpect(status().isUnauthorized());
  }

  @Test
  void aDeferredAttemptHasNoScoreButKeepsItsHistory() throws Exception {
    UUID incident = UUID.randomUUID();
    jdbc.update("INSERT INTO llm.evaluator_incidents (organization_id, id, reason_code) VALUES ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'PROVIDER_DOWN')", incident);
    UUID attempt = deferred(course, "DEFERRED", incident);

    JsonNode view = body(mvc.perform(teacher(detail(course, attempt))).andExpect(status().isOk()));

    assertThat(view.get("state").asText()).isEqualTo("DEFERRED");
    assertThat(view.has("score")).isFalse();
    assertThat(view.has("confidence")).isFalse();
    assertThat(view.get("retry_count").asInt()).isEqualTo(2);
    assertThat(view.get("last_reason").asText()).isEqualTo("PROVIDER_DOWN");
    assertThat(view.get("incident_id").asText()).isEqualTo(incident.toString());
    assertThat(view.get("dimensions")).isEmpty();
    assertThat(view.get("transcript").get("total").asInt()).isEqualTo(2);
    assertNoInternals(view);
  }

  @Test
  void anExhaustedAttemptHasAnEmptyTranscriptNotAnError() throws Exception {
    UUID attempt = deferred(course, "RETRY_EXHAUSTED", null);

    JsonNode transcript = body(mvc.perform(teacher(detail(course, attempt))).andExpect(status().isOk()))
        .get("transcript");

    assertThat(transcript.get("items")).isEmpty();
    assertThat(transcript.get("total").asInt()).isZero();
  }

  @Test
  void aCompletedDeferralDoesNotDuplicateThePublishedAttempt() throws Exception {
    UUID attempt = published(course, 70, "0.80", 2);
    insertDeferred(attempt, course, "COMPLETED", null);

    JsonNode page = body(mvc.perform(teacher(list(course))).andExpect(status().isOk()));

    assertThat(page.get("total").asInt()).isEqualTo(1);
    assertThat(page.get("items")).hasSize(1);
    assertThat(page.get("items").get(0).get("state").asText()).isEqualTo("PUBLISHED");
    JsonNode detail = body(mvc.perform(teacher(detail(course, attempt))).andExpect(status().isOk()));
    assertThat(detail.get("state").asText()).isEqualTo("PUBLISHED");
  }

  @Test
  void theListMixesBothTablesNewestFirstAndPaginatesCoherently() throws Exception {
    List<UUID> expected = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      expected.add(0, published(course, 50 + i * 10, "0.70", 1));
      expected.add(0, deferred(course, "DEFERRED", null));
    }
    published(UUID.randomUUID(), 99, "0.70", 1);

    JsonNode first = body(mvc.perform(teacher(list(course).param("size", "4"))).andExpect(status().isOk()));
    JsonNode second = body(mvc.perform(teacher(list(course).param("size", "4").param("page", "1")))
        .andExpect(status().isOk()));

    assertThat(first.get("total").asInt()).isEqualTo(6);
    assertThat(first.get("items")).hasSize(4);
    assertThat(second.get("items")).hasSize(2);
    List<String> ids = new ArrayList<>();
    first.get("items").forEach(i -> ids.add(i.get("attempt_id").asText()));
    second.get("items").forEach(i -> ids.add(i.get("attempt_id").asText()));
    assertThat(ids).containsExactlyElementsOf(expected.stream().map(UUID::toString).toList());
    assertThat(first.toString()).doesNotContain("transcript");
  }

  @Test
  void filtersByStateAndScoreRange() throws Exception {
    published(course, 30, "0.70", 1);
    published(course, 60, "0.70", 1);
    published(course, 90, "0.70", 1);
    deferred(course, "DEFERRED", null);
    deferred(course, "RETRY_EXHAUSTED", null);

    assertThat(total(list(course).param("state", "PUBLISHED"))).isEqualTo(3);
    assertThat(total(list(course).param("state", "RETRY_EXHAUSTED"))).isEqualTo(1);
    assertThat(total(list(course).param("state", "RUNNING"))).isZero();
    assertThat(total(list(course).param("min_score", "50"))).isEqualTo(2);
    assertThat(total(list(course).param("max_score", "60"))).isEqualTo(2);
    assertThat(total(list(course).param("min_score", "50").param("max_score", "70"))).isEqualTo(1);
    // El filtro de puntaje excluye las diferidas, que no tienen nota.
    assertThat(total(list(course).param("min_score", "0").param("state", "DEFERRED"))).isZero();
    assertThat(total(list(course))).isEqualTo(5);
  }

  @Test
  void invalidFiltersAreA400() throws Exception {
    for (String[] bad :
        new String[][] {
          {"min_score", "80", "max_score", "20"},
          {"min_score", "-1"},
          {"max_score", "101"},
          {"min_score", "abc"},
          {"state", "COMPLETED"},
          {"size", "0"},
          {"size", "101"},
          {"page", "-1"}
        }) {
      MockHttpServletRequestBuilder request = list(course);
      for (int i = 0; i < bad.length; i += 2) {
        request.param(bad[i], bad[i + 1]);
      }
      mvc.perform(teacher(request)).andExpect(status().isBadRequest());
    }
  }

  @Test
  void aCourseWithoutAttemptsIsAnEmptyPageAndTeachersNeverSeeOtherCourses() throws Exception {
    published(UUID.randomUUID(), 80, "0.90", 1);

    JsonNode page = body(mvc.perform(teacher(list(course))).andExpect(status().isOk()));

    assertThat(page.get("items")).isEmpty();
    assertThat(page.get("total").asInt()).isZero();
    mvc.perform(teacher(list(UUID.randomUUID()), UUID.randomUUID(), course)).andExpect(status().isForbidden());
  }

  private int total(MockHttpServletRequestBuilder request) throws Exception {
    return body(mvc.perform(teacher(request)).andExpect(status().isOk())).get("total").asInt();
  }

  private MockHttpServletRequestBuilder list(UUID courseId) {
    return get("/api/llm/courses/{c}/evaluations", courseId);
  }

  private MockHttpServletRequestBuilder detail(UUID courseId, UUID attemptId) {
    return get("/api/llm/courses/{c}/attempts/{a}/evaluation", courseId, attemptId);
  }

  private MockHttpServletRequestBuilder teacher(MockHttpServletRequestBuilder request) {
    return asTeacher(request, course);
  }

  /** Docente de {@code enrolled}, que consulta un curso distinto del suyo. */
  private MockHttpServletRequestBuilder teacher(
      MockHttpServletRequestBuilder request, UUID requested, UUID enrolled) {
    return asTeacher(request, enrolled);
  }

  private void assertNoInternals(JsonNode view) {
    for (String forbidden : FORBIDDEN) {
      assertThat(view.toString()).doesNotContain(forbidden);
    }
  }

  private UUID published(UUID courseId, int score, String confidence, int messages) {
    UUID attempt = UUID.randomUUID();
    UUID evaluation = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO llm.published_evaluations (id, attempt_id, course_cohort_id, learner_id,"
            + " rubric_version_id, rubric_kind, provider, model_version_id, prompt_version,"
            + " policy_version, evaluated_content_hash, score, confidence, effective_prompt,"
            + " request_id, traceparent, organization_id)"
            + " VALUES (?, ?, ?, ?, ?::uuid, 'MODULAR_CUSTOM', 'fake',"
            + " 'fake-evaluator-v1', 'p-1', 'pol-1', ?, ?, ?::numeric, ?, 'req-1', ?, '"
            + "a0000000-0000-4000-8000-000000000001'::uuid)",
        evaluation, attempt, courseId, UUID.randomUUID(), SEEDED_RUBRIC, "a".repeat(64), score,
        confidence, PROMPT, "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    jdbc.update(
        "INSERT INTO llm.published_evaluation_dimensions (evaluation_id, dimension_key, label,"
            + " weight, display_order, score) VALUES (?, 'clarity', 'Claridad', 60, 1, ?),"
            + " (?, 'efficiency', 'Eficiencia', 40, 2, ?)",
        evaluation, score, evaluation, score);
    jdbc.update(
        "INSERT INTO llm.published_evaluation_justifications (evaluation_id, dimension_key,"
            + " justification) VALUES (?, 'clarity', 'Clara')",
        evaluation);
    jdbc.update(
        "INSERT INTO llm.published_evaluation_transcripts (evaluation_id, transcript)"
            + " VALUES (?, ?::jsonb)",
        evaluation, transcript(messages));
    return attempt;
  }

  private UUID deferred(UUID courseId, String state, UUID incident) {
    UUID attempt = UUID.randomUUID();
    insertDeferred(attempt, courseId, state, incident);
    return attempt;
  }

  private void insertDeferred(UUID attempt, UUID courseId, String state, UUID incident) {
    boolean withTranscript = "DEFERRED".equals(state) || "RUNNING".equals(state);
    jdbc.update(
        "INSERT INTO llm.deferred_evaluations (attempt_id, course_cohort_id, learner_id,"
            + " transcript, retry_count, state, last_reason, incident_id, organization_id)"
            + " VALUES (?, ?, ?, ?::jsonb, 2, ?, 'PROVIDER_DOWN', ?,"
            + " 'a0000000-0000-4000-8000-000000000001'::uuid)",
        attempt, courseId, UUID.randomUUID(), withTranscript ? transcript(2) : null, state, incident);
  }

  private static String transcript(int messages) {
    StringBuilder json = new StringBuilder("[");
    for (int i = 0; i < messages; i++) {
      json.append(i == 0 ? "" : ",").append("{\"role\":\"STUDENT\",\"content\":\"m").append(i).append("\"}");
    }
    return json.append("]").toString();
  }
}
