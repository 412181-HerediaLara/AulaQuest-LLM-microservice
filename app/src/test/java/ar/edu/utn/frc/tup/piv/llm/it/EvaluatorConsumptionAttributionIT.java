package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** US #7849: cada llamada del evaluador queda en {@code llm.ai_call_log} atribuida al dominio
 * {@code evaluator}, al curso y al alumno del intento, de punta a punta con la base real. */
class EvaluatorConsumptionAttributionIT extends AbstractIntegrationIT {

  private static final String TRANSCRIPT_TEXT = "mi solucion usa recursion con memoizacion";

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private DeferredEvaluationRetryWorker worker;
  @Autowired private PlatformTransactionManager transactionManager;

  @BeforeEach
  void cleanState() {
    purgeCallLog(null);
    jdbc.update("DELETE FROM llm.event_outbox");
    jdbc.update("DELETE FROM llm.deferred_evaluation_resumptions");
    jdbc.update("DELETE FROM llm.deferred_evaluation_failures");
    jdbc.update("DELETE FROM llm.deferred_evaluations");
    jdbc.update("DELETE FROM llm.evaluator_incidents");
  }

  @AfterEach
  void restore() {
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
  }

  @Test
  void everyCallOfTheStagedEvaluationLeavesARowWithTheSameCourseAndLearner() {
    ClosedAttempt attempt = attempt();

    assertThat(evaluateAsConsumer(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    // El perfil por defecto es escalonado: dos llamadas que coinciden alcanzan. Cada una queda
    // registrada y con la misma atribución.
    List<Map<String, Object>> rows = callRows();
    assertThat(rows).hasSize(2);
    assertThat(rows).allSatisfy(row -> {
      assertThat(row.get("domain")).isEqualTo("evaluator");
      assertThat(row.get("function_key")).isEqualTo("EVALUATOR");
      assertThat(row.get("course_cohort_id")).isEqualTo(attempt.courseCohortId());
      assertThat(row.get("user_id")).isEqualTo(attempt.learnerId());
      assertThat(row.get("outcome")).isEqualTo("OK");
    });
  }

  @Test
  void theCallRowCarriesNeitherTheTranscriptNorTheAttemptId() {
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);

    List<String> stored = jdbc.queryForList("SELECT t::text FROM llm.ai_call_log t", String.class);

    assertThat(stored).hasSize(2).allSatisfy(
        row -> assertThat(row).doesNotContain(TRANSCRIPT_TEXT, attempt.attemptId().toString()));
  }

  @Test
  void aRetriedEvaluationIsAttributedLikeTheFirstOneAndPublishesASingleScore() {
    jdbc.update("UPDATE llm.function_model_config SET enabled = false WHERE function = 'evaluator'");
    ClosedAttempt attempt = attempt();
    assertThat(evaluateAsConsumer(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
    jdbc.update(
        "UPDATE llm.deferred_evaluations SET next_retry_at = now() - interval '1 second',"
            + " next_attempt_at = now() - interval '1 second'"
            + " WHERE attempt_id = ?",
        attempt.attemptId());

    worker.retryDue();

    List<Map<String, Object>> rows = callRows();
    assertThat(rows).hasSize(2);
    assertThat(rows).allSatisfy(row -> {
      assertThat(row.get("domain")).isEqualTo("evaluator");
      assertThat(row.get("course_cohort_id")).isEqualTo(attempt.courseCohortId());
      assertThat(row.get("user_id")).isEqualTo(attempt.learnerId());
    });
    assertThat(published(attempt)).isEqualTo(1);
  }

  @Test
  void aResentClosedNoticeDoesNotCallTheModelNorAddARowAgain() {
    ClosedAttempt attempt = attempt();
    evaluateAsConsumer(attempt);

    assertThat(evaluateAsConsumer(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    assertThat(callRows()).hasSize(2);
    assertThat(published(attempt)).isEqualTo(1);
  }

  private List<Map<String, Object>> callRows() {
    return jdbc.queryForList(
        "SELECT domain, function_key, course_cohort_id, user_id, outcome FROM llm.ai_call_log");
  }

  private int published(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?",
        Integer.class,
        attempt.attemptId());
  }

  private EvaluationOutcome evaluateAsConsumer(ClosedAttempt attempt) {
    return evaluation.evaluate(attempt);
  }

  private ClosedAttempt attempt() {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", TRANSCRIPT_TEXT);
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return new ClosedAttempt(UUID.randomUUID(), course, UUID.randomUUID(), UUID.randomUUID(), transcript);
  }
}
