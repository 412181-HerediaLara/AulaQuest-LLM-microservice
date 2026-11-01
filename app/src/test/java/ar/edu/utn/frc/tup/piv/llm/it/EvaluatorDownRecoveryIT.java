package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredEvaluationEntry;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** US #369 (tarea #769): ciclo evaluador caído → recuperación → sin duplicar, contra la base real. */
class EvaluatorDownRecoveryIT extends AbstractIntegrationIT {

  private static final String TRANSCRIPT_TEXT = "el alumno pregunta por la recursion";

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private DeferredEvaluationRetryWorker worker;
  @Autowired private DeferredEvaluationRepository deferred;
  @Autowired private PlatformTransactionManager transactionManager;

  private UUID originalRubricId;

  @BeforeEach
  void cleanState() {
    jdbc.update("DELETE FROM llm.event_outbox");
    jdbc.update("DELETE FROM llm.deferred_evaluation_resumptions");
    jdbc.update("DELETE FROM llm.deferred_evaluation_failures");
    jdbc.update("DELETE FROM llm.deferred_evaluations");
    jdbc.update("DELETE FROM llm.evaluator_incidents");
    originalRubricId = (UUID) ReflectionTestUtils.getField(evaluation, "rubricVersionId");
  }

  @AfterEach
  void restore() {
    ReflectionTestUtils.setField(evaluation, "rubricVersionId", originalRubricId);
    evaluatorUp();
  }

  @Test
  void aDownEvaluatorDefersRecordsOneIncidentAndPersistsNoScore() {
    evaluatorDown();
    ClosedAttempt first = attempt();
    ClosedAttempt second = attempt();

    assertThat(evaluateAsConsumer(first)).isEqualTo(EvaluationOutcome.DEFERRED);
    assertThat(evaluateAsConsumer(second)).isEqualTo(EvaluationOutcome.DEFERRED);

    assertThat(outboxCount("SCORE_DEFERRED", first.attemptId().toString())).isEqualTo(1);
    assertThat(deferredReason(first)).isEqualTo("MODEL_UNAVAILABLE");
    assertThat(outboxCount("SCORE_CALCULATED", first.attemptId().toString())).isZero();
    assertThat(publishedCount(first)).isZero();
    DeferredEvaluationEntry row = deferred.findByAttemptId(first.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("DEFERRED");
    assertThat(row.retryCount()).isZero();
    assertThat(row.attempt().transcript()).isEqualTo(first.transcript());
    assertThat(row.attempt().incidentId()).isNotNull();
    assertThat(openIncidents()).isEqualTo(1);
    assertThat(eventCount("EVALUATOR_UNAVAILABLE")).isEqualTo(1);
    assertThat(deferred.findByAttemptId(second.attemptId()).orElseThrow().attempt().incidentId())
        .isEqualTo(row.attempt().incidentId());
  }

  @Test
  void theRecoveredEvaluatorScoresEachAttemptOnceAndResolvesTheIncident() {
    evaluatorDown();
    ClosedAttempt first = attempt();
    ClosedAttempt second = attempt();
    evaluateAsConsumer(first);
    evaluateAsConsumer(second);
    UUID incidentId = deferred.findByAttemptId(first.attemptId()).orElseThrow().attempt().incidentId();

    evaluatorUp();
    makeDue(first, second);
    worker.retryDue();

    for (ClosedAttempt attempt : List.of(first, second)) {
      assertThat(outboxCount("SCORE_CALCULATED", attempt.attemptId().toString())).isEqualTo(1);
      assertThat(publishedCount(attempt)).isEqualTo(1);
      DeferredEvaluationEntry row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
      assertThat(row.state()).isEqualTo("COMPLETED");
      assertThat(row.retryCount()).isEqualTo(1);
      assertThat(row.schedule().lastAttemptAt()).isNotNull();
      assertThat(row.attempt().transcript()).as("la transcripción se purga al completar").isNull();
    }
    assertThat(jdbc.queryForObject(
            "SELECT status FROM llm.evaluator_incidents WHERE id = ?", String.class, incidentId))
        .isEqualTo("RESOLVED");
    assertThat(eventCount("EVALUATOR_RECOVERED")).isEqualTo(1);
    assertThat(jdbc.queryForObject(
            "SELECT message_key FROM llm.event_outbox WHERE event_type = 'EVALUATOR_RECOVERED'",
            String.class))
        .isEqualTo(incidentId.toString());
  }

  @Test
  void aRetriedEvaluationIsStoredWithTheCompleteTraceOfTheRetry() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);

    evaluatorUp();
    makeDue(attempt);
    worker.retryDue();

    Map<String, Object> stored =
        jdbc.queryForMap(
            "SELECT request_id, traceparent FROM llm.published_evaluations WHERE attempt_id = ?",
            attempt.attemptId());
    assertThat(TraceContext.isValidRequestId((String) stored.get("request_id"))).isTrue();
    assertThat(TraceContext.isValidTraceparent((String) stored.get("traceparent")))
        .as("el reintento guarda el traceparent, no solo el request id")
        .isTrue();
  }

  @Test
  void neitherAnotherWorkerPassNorAResendWithANewEventIdDuplicatesTheScore() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);
    evaluatorUp();
    makeDue(attempt);
    worker.retryDue();
    int eventsAfterRecovery = totalEvents();

    worker.retryDue();
    // Lo que hace el consumidor ante un ATTEMPT_CLOSED reenviado con un eventId nuevo.
    assertThat(evaluateAsConsumer(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    assertThat(totalEvents()).isEqualTo(eventsAfterRecovery);
    assertThat(outboxCount("SCORE_CALCULATED", attempt.attemptId().toString())).isEqualTo(1);
    assertThat(publishedCount(attempt)).isEqualTo(1);
  }

  @Test
  void aResponseWithoutAllTheDimensionsIsDeferredAsInvalidWithoutAnIncident() {
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-invalid");
    ClosedAttempt attempt = attempt();

    assertThat(evaluateAsConsumer(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    assertThat(deferredReason(attempt)).isEqualTo("INVALID_MODEL_RESPONSE");
    assertThat(publishedCount(attempt)).isZero();
    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().lastReason())
        .isEqualTo("INVALID_MODEL_RESPONSE");
    assertThat(openIncidents()).isZero();
  }

  @Test
  void anInvalidRubricIsDeferredAsRubricUnavailable() {
    ReflectionTestUtils.setField(evaluation, "rubricVersionId", UUID.randomUUID());
    ClosedAttempt attempt = attempt();

    assertThat(evaluateAsConsumer(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    assertThat(deferredReason(attempt)).isEqualTo("RUBRIC_UNAVAILABLE");
    assertThat(publishedCount(attempt)).isZero();
    assertThat(openIncidents()).isZero();
  }

  @Test
  void exhaustingTheRetriesLeavesTheAttemptLongPendingAndAnnouncesItOnce() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET max_retries = 1 WHERE attempt_id = ?",
        attempt.attemptId());
    makeDue(attempt);

    worker.retryDue();
    worker.retryDue();

    DeferredEvaluationEntry row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("RETRY_EXHAUSTED");
    assertThat(row.retryCount()).isEqualTo(1);
    assertThat(row.attempt().transcript()).as("la transcripción se purga al agotar").isNull();
    assertThat(outboxCount("SCORE_DEFERRED_RETRY_EXHAUSTED", attempt.attemptId().toString()))
        .isEqualTo(1);
    assertThat(publishedCount(attempt)).isZero();
    assertThat(openIncidents()).as("sin intentos por reintentar el incidente se cierra").isZero();
    assertThat(eventCount("EVALUATOR_RECOVERED"))
        .as("cerrar por agotamiento no es una recuperación")
        .isZero();
  }

  @Test
  void whenEveryRowExhaustsTheIncidentClosesAndTheNextOutageIsAnnouncedAgain() {
    evaluatorDown();
    ClosedAttempt first = attempt();
    ClosedAttempt second = attempt();
    evaluateAsConsumer(first);
    evaluateAsConsumer(second);
    jdbc.update("UPDATE llm.deferred_evaluations SET max_retries = 1");
    makeDue(first, second);

    worker.retryDue();
    makeDue(first, second);
    worker.retryDue();

    assertThat(eventCount("SCORE_DEFERRED_RETRY_EXHAUSTED")).isEqualTo(2);
    assertThat(openIncidents()).isZero();
    assertThat(eventCount("EVALUATOR_RECOVERED")).isZero();

    evaluateAsConsumer(attempt());

    assertThat(openIncidents()).isEqualTo(1);
    assertThat(eventCount("EVALUATOR_UNAVAILABLE"))
        .as("una caída nueva no se une en silencio a la vieja")
        .isEqualTo(2);
  }

  @Test
  void aRunningRowAbandonedByADeadWorkerIsRecoveredAndRetried() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);
    UUID incidentId = deferred.findByAttemptId(attempt.attemptId()).orElseThrow().attempt().incidentId();
    abandonAsRunning(attempt, 1);

    evaluatorUp();
    worker.retryDue();

    DeferredEvaluationEntry row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("COMPLETED");
    assertThat(row.retryCount()).as("el reintento abandonado cuenta").isEqualTo(2);
    assertThat(publishedCount(attempt)).isEqualTo(1);
    assertThat(incidentStatus(incidentId)).isEqualTo("RESOLVED");
    assertThat(eventCount("EVALUATOR_RECOVERED")).isEqualTo(1);
  }

  @Test
  void anAbandonedRunningRowWithNoRetriesLeftIsExhaustedInsteadOfStuck() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);
    abandonAsRunning(attempt, 5);

    worker.retryDue();

    DeferredEvaluationEntry row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("RETRY_EXHAUSTED");
    assertThat(row.attempt().transcript()).isNull();
    assertThat(outboxCount("SCORE_DEFERRED_RETRY_EXHAUSTED", attempt.attemptId().toString()))
        .isEqualTo(1);
    assertThat(openIncidents()).isZero();
  }

  @Test
  void aRunningRowStillInsideItsLeaseIsLeftAlone() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);
    abandonAsRunning(attempt, 1);
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET lease_until = now() + interval '1 hour'"
            + " WHERE attempt_id = ?",
        attempt.attemptId());

    worker.retryDue();

    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().state())
        .isEqualTo("RUNNING");
  }

  @Test
  void aResendWhileTheRowIsRunningWithTheEvaluatorDownKeepsOneRowAndOneIncident() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);
    abandonAsRunning(attempt, 1);
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET lease_until = now() + interval '1 hour'"
            + " WHERE attempt_id = ?",
        attempt.attemptId());

    assertThat(evaluateAsConsumer(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    DeferredEvaluationEntry row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).as("el reenvío no roba un lease vigente").isEqualTo("RUNNING");
    assertThat(row.retryCount()).as("sin reiniciar el presupuesto").isEqualTo(1);
    assertThat(deferred.recordRetryFailure(attempt.attemptId(), null, Instant.now().plusSeconds(60)))
        .as("el reintento en vuelo que termina después no rompe nada")
        .isFalse();
    assertThat(rowCount(attempt)).isEqualTo(1);
    assertThat(openIncidents()).isEqualTo(1);
    assertThat(eventCount("EVALUATOR_UNAVAILABLE")).isEqualTo(1);
  }

  @Test
  void aResendEvaluatedByTheNormalPathWhileRunningResolvesTheIncident() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);
    UUID incidentId = deferred.findByAttemptId(attempt.attemptId()).orElseThrow().attempt().incidentId();
    abandonAsRunning(attempt, 1);
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET lease_until = now() + interval '1 hour'"
            + " WHERE attempt_id = ?",
        attempt.attemptId());

    evaluatorUp();
    assertThat(evaluateAsConsumer(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);
    assertThat(publishedCount(attempt)).isZero();
    jdbc.update("UPDATE llm.deferred_evaluations SET lease_until = now() - interval '1 second'"
        + " WHERE attempt_id = ?", attempt.attemptId());
    worker.retryDue();

    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().state())
        .isEqualTo("COMPLETED");
    assertThat(publishedCount(attempt)).isEqualTo(1);
    assertThat(incidentStatus(incidentId)).isEqualTo("RESOLVED");
    assertThat(eventCount("EVALUATOR_RECOVERED")).isEqualTo(1);
  }

  @Test
  void noDeferralOrIncidentEventCarriesTheTranscriptOrTheProviderDetail() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET max_retries = 1 WHERE attempt_id = ?",
        attempt.attemptId());
    makeDue(attempt);
    worker.retryDue();

    List<Map<String, Object>> payloads =
        jdbc.queryForList("SELECT event_type, payload::text AS body FROM llm.event_outbox");
    assertThat(payloads).extracting(row -> row.get("event_type"))
        .contains("SCORE_DEFERRED", "EVALUATOR_UNAVAILABLE", "SCORE_DEFERRED_RETRY_EXHAUSTED");
    for (Map<String, Object> payload : payloads) {
      String body = (String) payload.get("body");
      assertThat(body).doesNotContain("transcript", TRANSCRIPT_TEXT, "deshabilitada");
    }
  }

  @Test
  void aFinishedRowCannotKeepItsTranscript() {
    evaluatorDown();
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE llm.deferred_evaluations SET state = 'COMPLETED' WHERE attempt_id = ?",
                    attempt.attemptId()))
        .hasMessageContaining("check");
  }

  private EvaluationOutcome evaluateAsConsumer(ClosedAttempt attempt) {
    // El consumidor de ATTEMPT_CLOSED cede el claim a fases transaccionales cortas.
    return evaluation.evaluate(attempt);
  }

  private ClosedAttempt attempt() {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", TRANSCRIPT_TEXT);
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), transcript);
  }

  private void evaluatorDown() {
    jdbc.update("UPDATE llm.function_model_config SET enabled = false WHERE function = 'evaluator'");
  }

  private void evaluatorUp() {
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
  }

  private void makeDue(ClosedAttempt... attempts) {
    for (ClosedAttempt attempt : attempts) {
      jdbc.update(
          "UPDATE llm.deferred_evaluations SET next_retry_at = now() - interval '1 second',"
              + " next_attempt_at = now() - interval '1 second'"
              + " WHERE attempt_id = ?",
          attempt.attemptId());
    }
  }

  /** Deja la fila como la dejaría un worker que murió entre el claim y el reintento. */
  private void abandonAsRunning(ClosedAttempt attempt, int retryCount) {
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET state = 'RUNNING', retry_count = ?,"
            + " lease_until = now() - interval '1 second',"
            + " updated_at = now() - interval '1 hour' WHERE attempt_id = ?",
        retryCount,
        attempt.attemptId());
  }

  private String incidentStatus(UUID incidentId) {
    return jdbc.queryForObject(
        "SELECT status FROM llm.evaluator_incidents WHERE id = ?", String.class, incidentId);
  }

  private int rowCount(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.deferred_evaluations WHERE attempt_id = ?",
        Integer.class,
        attempt.attemptId());
  }

  private String deferredReason(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT payload->>'reason' FROM llm.event_outbox WHERE event_type = 'SCORE_DEFERRED'"
            + " AND message_key = ? ORDER BY occurred_at DESC LIMIT 1",
        String.class,
        attempt.attemptId().toString());
  }

  private int outboxCount(String eventType, String key) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.event_outbox WHERE event_type = ? AND message_key = ?",
        Integer.class,
        eventType,
        key);
  }

  private int eventCount(String eventType) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.event_outbox WHERE event_type = ?", Integer.class, eventType);
  }

  private int totalEvents() {
    return jdbc.queryForObject("SELECT count(*) FROM llm.event_outbox", Integer.class);
  }

  private int publishedCount(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?",
        Integer.class,
        attempt.attemptId());
  }

  private int openIncidents() {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.evaluator_incidents WHERE status = 'OPEN'", Integer.class);
  }
}
