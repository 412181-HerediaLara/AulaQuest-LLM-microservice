package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldExpiryWorker;
import ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Fase 4a (ADR-032, decisión 8): con la función EVALUATOR cortada por la política de la organización el
 * intento no se evalúa ni cuenta como evaluador caído: espera con su causa y su plazo, lo despierta el
 * despertador cuando la política lo deja servir y, vencido el plazo, pasa a corrección manual. Contra la base
 * real. */
class EvaluatorPolicyHoldIT extends AbstractIntegrationIT {
  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private DeferredEvaluationRetryWorker worker;
  @Autowired private DeferredEvaluationRepository deferred;
  @Autowired private AiHoldWakeup wakeup;
  @Autowired private AiHoldExpiryWorker expiry;
  @Autowired private OrganizationScopeContext organizationScope;

  private final UUID course = UUID.randomUUID();
  private OrganizationScopeContext.Binding organizationBinding;

  @BeforeEach
  void cleanTheQueue() {
    organizationBinding = organizationScope.bindOrganization(TestOrganization.ID);
    jdbc.update("DELETE FROM llm.event_outbox");
    jdbc.update("DELETE FROM llm.deferred_evaluation_resumptions");
    jdbc.update("DELETE FROM llm.deferred_evaluation_failures");
    jdbc.update("DELETE FROM llm.deferred_evaluations");
    jdbc.update("DELETE FROM llm.evaluator_incidents");
    jdbc.update("INSERT INTO llm.course_organizations (course_id, organization_id) VALUES (?, ?)"
        + " ON CONFLICT (course_id) DO NOTHING", course, TestOrganization.ID);
  }

  @AfterEach
  void dropThePolicy() {
    jdbc.update("delete from llm.function_availability_policy where function = 'evaluator'");
    organizationBinding.close();
  }

  @Test
  void teacherKeyOnlyWithoutKeyHoldsTheAttemptWithItsCauseAndDeadlineWithoutAnEvaluatorIncident() {
    policy("TEACHER_KEY_ONLY", 48);
    ClosedAttempt attempt = attemptOf();
    Instant before = Instant.now();

    EvaluationOutcome outcome = evaluation.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.POLICY_PENDING);
    var row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("DEFERRED");
    assertThat(row.retryCount()).as("esperar la política no cuenta como reintento").isZero();
    assertThat(row.attempt().transcript()).as("el intento no se pierde").isEqualTo(attempt.transcript());
    assertThat(column(attempt, "deferral_cause", String.class)).isEqualTo("FUNCTION_REQUIRES_TEACHER_KEY");
    assertThat(column(attempt, "ai_hold_until", Timestamp.class).toInstant())
        .isBetween(before.plus(Duration.ofHours(48)).minusSeconds(5), Instant.now().plus(Duration.ofHours(48)));
    assertThat(column(attempt, "next_retry_at", Timestamp.class)).as("retenido: ningún claim lo toma").isNull();
    assertThat(outbox("SCORE_DEFERRED", attempt)).as("no es una caída del evaluador").isZero();
    assertThat(outbox("SCORE_CALCULATED", attempt)).isZero();
    assertThat(count("SELECT count(*) FROM llm.evaluator_incidents")).isZero();
    assertThat(evaluatorCalls()).as("no se invocó al modelo").isZero();
  }

  @Test
  void aFunctionSwitchedOffHoldsItWithTheOffCause() {
    policy("OFF", 72);
    ClosedAttempt attempt = attemptOf();

    assertThat(evaluation.evaluate(attempt)).isEqualTo(EvaluationOutcome.POLICY_PENDING);

    assertThat(column(attempt, "deferral_cause", String.class)).isEqualTo("FUNCTION_OFF");
    assertThat(column(attempt, "last_reason", String.class)).isEqualTo("FUNCTION_OFF");
  }

  @Test
  void withoutAPolicyRowNothingChangesAndTheAttemptIsEvaluated() {
    ClosedAttempt attempt = attemptOf();

    assertThat(evaluation.evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    assertThat(column(attempt, "ai_hold_until", Timestamp.class)).isNull();
    assertThat(outbox("SCORE_CALCULATED", attempt)).isEqualTo(1);
  }

  @Test
  void theWakeupKeepsItHeldWhileThePolicyStillCutsAndResumesItWhenTheCourseGoesBackToOrganization() {
    policy("TEACHER_KEY_ONLY", 72);
    ClosedAttempt attempt = attemptOf();
    evaluation.evaluate(attempt);
    Timestamp deadline = column(attempt, "ai_hold_until", Timestamp.class);

    wakeup.wake(course);
    worker.retryDue();

    assertThat(column(attempt, "next_retry_at", Timestamp.class)).as("la política sigue cortando").isNull();
    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().retryCount()).isZero();

    policy("ORGANIZATION", 72);
    wakeup.wake(course);
    assertThat(column(attempt, "next_retry_at", Timestamp.class)).as("despertado").isNotNull();
    assertThat(column(attempt, "ai_hold_until", Timestamp.class)).as("conserva su plazo").isEqualTo(deadline);
    worker.retryDue();

    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().state()).isEqualTo("COMPLETED");
    assertThat(column(attempt, "ai_hold_until", Timestamp.class)).isNull();
    assertThat(outbox("SCORE_CALCULATED", attempt)).isEqualTo(1);
    assertThat(outbox("SCORE_DEFERRED", attempt)).isZero();
  }

  @Test
  void theFiveMinuteReviewResumesWhatThePolicyNowLetsServe() {
    policy("OFF", 72);
    ClosedAttempt attempt = attemptOf();
    evaluation.evaluate(attempt);

    policy("ORGANIZATION", 72);
    wakeup.review();

    assertThat(column(attempt, "next_retry_at", Timestamp.class)).isNotNull();
  }

  @Test
  void aHoldPastItsDeadlineExpiresToRetryExhaustedAndAnnouncesIt() {
    policy("OFF", 72);
    ClosedAttempt attempt = attemptOf();
    evaluation.evaluate(attempt);
    ClosedAttempt later = attemptOf();
    evaluation.evaluate(later);
    jdbc.update("update llm.deferred_evaluations set ai_hold_until = now() - interval '1 minute'"
        + " where attempt_id = ?", attempt.attemptId());

    expiry.expire();

    var expired = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(expired.state()).isEqualTo("RETRY_EXHAUSTED");
    assertThat(expired.attempt().transcript()).as("se descarta como al agotar reintentos").isNull();
    assertThat(column(attempt, "ai_hold_until", Timestamp.class)).isNull();
    assertThat(outbox("SCORE_DEFERRED_RETRY_EXHAUSTED", attempt)).isEqualTo(1);
    assertThat(deferred.findByAttemptId(later.attemptId()).orElseThrow().state())
        .as("el que todavía tiene plazo sigue retenido").isEqualTo("DEFERRED");
    assertThat(outbox("SCORE_DEFERRED_RETRY_EXHAUSTED", later)).isZero();
  }

  @Test
  void theSummaryShowsTheHeldAttemptsWithTheirCauseAndTheSoonestDeadline() throws Exception {
    policy("TEACHER_KEY_ONLY", 24);
    evaluation.evaluate(attemptOf());
    evaluation.evaluate(attemptOf());

    mvc.perform(asHumanTeacher(get("/api/llm/courses/{c}/deferred-evaluation-summary", course), course))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_count").value(2))
        .andExpect(jsonPath("$.held_count").value(2))
        .andExpect(jsonPath("$.held_by_cause.FUNCTION_REQUIRES_TEACHER_KEY").value(2))
        .andExpect(jsonPath("$.next_hold_expires_at").exists())
        .andExpect(jsonPath("$.attempt_id").doesNotExist());
  }

  @Test
  void theSummaryOfACourseWithNothingHeldReportsZeroAndNoDeadline() throws Exception {
    mvc.perform(asHumanTeacher(get("/api/llm/courses/{c}/deferred-evaluation-summary", course), course))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.held_count").value(0))
        .andExpect(jsonPath("$.next_hold_expires_at").doesNotExist());
  }

  @Test
  void theWakeupLeavesHeldPracticalsRunnableNowWithoutTouchingTheirDeadline() {
    UUID inference = UUID.randomUUID();
    jdbc.update("insert into llm.inference_operations (caller_service, course_cohort_id, inference_id,"
        + " request_sha256, purpose, status, waiting_reason, request_payload, estimated_usd, ai_hold_until,"
        + " lease_until, idempotency_expires_at, organization_id) values ('practical-challenge-service', ?, ?, ?,"
        + " 'PRACTICAL_GRADER', 'WAITING', 'FUNCTION_OFF', '{}'::jsonb, 0.01, now() + interval '72 hours',"
        + " now() + interval '1 hour', now() + interval '1 year', ?)",
        course, inference, "a".repeat(64), TestOrganization.ID);

    wakeup.wake(course);

    assertThat(jdbc.queryForObject("select lease_until from llm.inference_operations where inference_id = ?",
        Timestamp.class, inference)).as("su worker lo retoma ya").isNull();
    assertThat(jdbc.queryForObject("select ai_hold_until from llm.inference_operations where inference_id = ?",
        Timestamp.class, inference)).as("no prorroga el plazo").isNotNull();
  }

  private void policy(String mode, int holdHours) {
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, ai_hold_hours)"
        + " values (?, 'evaluator', ?, ?) on conflict (organization_id, function)"
        + " do update set mode = excluded.mode, ai_hold_hours = excluded.ai_hold_hours",
        TestOrganization.ID, mode, holdHours);
  }

  private ClosedAttempt attemptOf() {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "el alumno pregunta por recursion");
    return new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), transcript);
  }

  private <T> T column(ClosedAttempt attempt, String column, Class<T> type) {
    return jdbc.queryForObject("select " + column + " from llm.deferred_evaluations where attempt_id = ?", type,
        attempt.attemptId());
  }

  private int evaluatorCalls() {
    return count("SELECT count(*) FROM llm.ai_call_log WHERE course_cohort_id = '" + course
        + "' AND domain = 'evaluator'");
  }

  private int outbox(String eventType, ClosedAttempt attempt) {
    return jdbc.queryForObject("SELECT count(*) FROM llm.event_outbox WHERE event_type = ? AND message_key = ?",
        Integer.class, eventType, attempt.attemptId().toString());
  }

  private int count(String sql) {
    return jdbc.queryForObject(sql, Integer.class);
  }
}
