package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** US #4423 de punta a punta: la nota explicada se publica, se guarda sin pisarse y el alumno la consulta. */
class ExplainedScoreFlowIT extends AbstractIntegrationIT {

  private static final String TRANSCRIPT_TEXT = "pregunto por la recursion";
  private static final String REQUEST_ID = "req-explained-it";
  private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext organizationScope;

  private UUID originalRubricId;

  @BeforeEach
  void cleanOutbox() {
    jdbc.update("DELETE FROM llm.event_outbox");
    originalRubricId = (UUID) ReflectionTestUtils.getField(evaluation, "rubricVersionId");
  }

  @AfterEach
  void restoreRubric() {
    ReflectionTestUtils.setField(evaluation, "rubricVersionId", originalRubricId);
    ReflectionTestUtils.setField(evaluation, "modularRubricsEnabled", false);
  }

  @Test
  void anEvaluatedAttemptIsPublishedAndStoredWithItsExplanation() throws Exception {
    ClosedAttempt attempt = evaluate();

    JsonNode payload = json.readTree(jdbc.queryForObject(
        "SELECT payload::text FROM llm.event_outbox WHERE event_type = 'SCORE_CALCULATED' AND message_key = ?",
        String.class, attempt.attemptId().toString()));
    assertThat(payload.get("justifications").size()).isEqualTo(5);
    assertThat(payload.get("justifications").get("clarity").asText()).isNotBlank();
    assertThat(payload.toString()).doesNotContain("confidence", TRANSCRIPT_TEXT, "Eres un evaluador");

    var stored = jdbc.queryForMap(
        "SELECT id, confidence, prompt_version, policy_version, effective_prompt, request_id, traceparent FROM llm.published_evaluations"
            + " WHERE attempt_id = ?", attempt.attemptId());
    assertThat(stored.get("confidence").toString()).isEqualTo("0.80");
    assertThat((String) stored.get("prompt_version")).hasSize(64);
    assertThat(stored.get("policy_version")).isEqualTo(AttemptEvaluationService.POLICY_VERSION);
    assertThat((String) stored.get("effective_prompt")).contains("\"justification\"");
    assertThat(stored.get("request_id")).isEqualTo(REQUEST_ID);
    assertThat(stored.get("traceparent")).isEqualTo(TRACEPARENT);
    UUID evaluationId = (UUID) stored.get("id");
    assertThat(jdbc.queryForObject(
        "SELECT count(*) FROM llm.published_evaluation_justifications WHERE evaluation_id = ?",
        Integer.class, evaluationId)).isEqualTo(5);
    assertThat(jdbc.queryForObject(
        "SELECT transcript::text FROM llm.published_evaluation_transcripts WHERE evaluation_id = ?",
        String.class, evaluationId)).contains(TRANSCRIPT_TEXT);
  }

  @Test
  void theLearnerReadsTranscriptBreakdownAndJustificationsWithoutInternals() throws Exception {
    ClosedAttempt attempt = evaluate();

    JsonNode view = body(mvc.perform(learner(attempt.learnerId(), evaluationOf(attempt.attemptId())))
        .andExpect(status().isOk()));

    assertThat(view.get("attempt_id").asText()).isEqualTo(attempt.attemptId().toString());
    assertThat(view.get("score").asInt()).isBetween(0, 100);
    assertThat(view.get("transcript").toString()).contains(TRANSCRIPT_TEXT);
    assertThat(view.get("dimensions").size()).isEqualTo(5);
    assertThat(view.get("dimensions").get(0).get("justification").asText()).isNotBlank();
    // Las variantes snake_case cubren el mismo arriesgue de filtrado ahora que el
    // cable migró: un interno serializado como effective_prompt se escaparía de
    // las claves camelCase originales. Se conservan ambas como guarda.
    assertThat(view.toString())
        .doesNotContain("confidence", "effectivePrompt", "promptVersion", "policyVersion",
            "evaluatedContentHash", "Anclas", "criterion",
            "effective_prompt", "prompt_version", "policy_version", "evaluated_content_hash");
  }

  @Test
  void anotherLearnersAttemptAnswersTheSame404AsAMissingOne() throws Exception {
    ClosedAttempt attempt = evaluate();

    JsonNode foreign = body(mvc.perform(learner(UUID.randomUUID(), evaluationOf(attempt.attemptId())))
        .andExpect(status().isNotFound()));
    JsonNode missing = body(mvc.perform(learner(attempt.learnerId(), evaluationOf(UUID.randomUUID())))
        .andExpect(status().isNotFound()));

    assertThat(foreign.get("detail")).isEqualTo(missing.get("detail"));
  }

  @Test
  void withoutTheReadScopeTheEndpointIsRejected() throws Exception {
    ClosedAttempt attempt = evaluate();

    mvc.perform(evaluationOf(attempt.attemptId())
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "practice-service")
            .header("X-Service-Scopes", "llm.tutor.interact")
            .header("X-Delegated-User", attempt.learnerId().toString()))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void theExplanationCannotBeEditedOrDeleted() {
    ClosedAttempt attempt = evaluate();
    UUID evaluationId = jdbc.queryForObject(
        "SELECT id FROM llm.published_evaluations WHERE attempt_id = ?", UUID.class, attempt.attemptId());

    assertThatThrownBy(() -> jdbc.update(
        "UPDATE llm.published_evaluation_justifications SET justification = 'otra' WHERE evaluation_id = ?",
        evaluationId)).hasMessageContaining("no se edita ni se borra");
    assertThatThrownBy(() -> jdbc.update(
        "DELETE FROM llm.published_evaluation_transcripts WHERE evaluation_id = ?", evaluationId))
        .hasMessageContaining("no se edita ni se borra");
  }

  @Test
  void noPublishedEvaluationTableCanBeTruncated() {
    evaluate();

    for (String table :
        new String[] {
          "published_evaluations",
          "published_evaluation_dimensions",
          "published_evaluation_justifications",
          "published_evaluation_transcripts"
        }) {
      // Sin CASCADE, las tablas padre ya las frena la clave foránea y las hojas, el trigger.
      assertThatThrownBy(() -> jdbc.execute("TRUNCATE llm." + table)).as("TRUNCATE llm.%s", table);
      // CASCADE salta las claves foráneas: ahí solo el trigger impide vaciar la tabla.
      assertThatThrownBy(() -> jdbc.execute("TRUNCATE llm." + table + " CASCADE"))
          .as("TRUNCATE llm.%s CASCADE", table)
          .hasMessageContaining("no se puede vaciar");
      assertThat(jdbc.queryForObject("SELECT count(*) FROM llm." + table, Integer.class))
          .as("filas de llm.%s tras los TRUNCATE rechazados", table)
          .isPositive();
    }
    // La tabla hoja sin CASCADE: el caso que reportó la revisión del PR.
    assertThatThrownBy(() -> jdbc.execute("TRUNCATE llm.published_evaluation_justifications"))
        .hasMessageContaining("no se puede vaciar");
  }

  @Test
  void aModularRubricOfSevenDimensionsGetsSevenJustifications() {
    UUID versionId = UUID.randomUUID();
    UUID familyId = UUID.randomUUID();
    jdbc.update("INSERT INTO llm.rubric_families (id, scope, name, created_by_user_id) VALUES (?, 'PLATFORM', ?, ?)",
        familyId, versionId.toString(), UUID.randomUUID());
    jdbc.update("INSERT INTO llm.rubric_version_v2 (id, family_id, version_no, state, rubric_kind,"
        + " created_by_user_id, name, published_at) VALUES (?, ?, 1, 'PUBLISHED', 'MODULAR_CUSTOM',"
        + " gen_random_uuid(), 'Siete', now())", versionId, familyId);
    String[] weights = {"14.28", "14.28", "14.28", "14.29", "14.29", "14.29", "14.29"};
    for (int i = 0; i < weights.length; i++) {
      jdbc.update("INSERT INTO llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label, criterion,"
          + " weight, anchors) VALUES (?, ?, ?, ?, ?::numeric, '{}'::jsonb)",
          versionId, "dim" + i, "Dim " + i, "criterio " + i, weights[i]);
    }
    ReflectionTestUtils.setField(evaluation, "rubricVersionId", versionId);
    // Las rúbricas modulares están apagadas por defecto hasta el OK de Tema 05.
    ReflectionTestUtils.setField(evaluation, "modularRubricsEnabled", true);

    ClosedAttempt attempt = evaluate();

    assertThat(jdbc.queryForObject(
        "SELECT count(*) FROM llm.published_evaluation_justifications j JOIN llm.published_evaluations e"
            + " ON e.id = j.evaluation_id WHERE e.attempt_id = ?", Integer.class, attempt.attemptId()))
        .isEqualTo(7);
  }

  private ClosedAttempt evaluate() {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", TRANSCRIPT_TEXT);
    UUID course = UUID.randomUUID();
    ownCourse(course);
    var attempt = new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), transcript);
    org.slf4j.MDC.put(ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext.REQUEST_ID_MDC_KEY, REQUEST_ID);
    org.slf4j.MDC.put(ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext.TRACEPARENT_MDC_KEY, TRACEPARENT);
    // Como el listener de ATTEMPT_CLOSED: la nota se publica en la organización del evento.
    try (var scope = organizationScope.bindOrganization(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)) {
      evaluation.evaluate(attempt);
    } finally {
      org.slf4j.MDC.clear();
    }
    return attempt;
  }

  private static MockHttpServletRequestBuilder evaluationOf(UUID attemptId) {
    return get("/api/llm/attempts/" + attemptId + "/evaluation");
  }

  private static MockHttpServletRequestBuilder learner(UUID learnerId, MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service")
        .header("X-Service-Scopes", "llm.evaluation.read")
        .header("X-Delegated-User", learnerId.toString());
  }
}
