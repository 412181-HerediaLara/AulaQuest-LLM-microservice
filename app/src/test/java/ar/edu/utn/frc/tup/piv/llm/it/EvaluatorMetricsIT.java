package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** US #4994 CA6/CA7: el contador de diferidos se incrementa por motivo y un
 * despliegue sin modelo activo produce el counter MODEL_UNAVAILABLE. */
class EvaluatorMetricsIT extends AbstractIntegrationIT {

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private MeterRegistry meters;
  @Autowired private PlatformTransactionManager transactionManager;

  @BeforeEach
  void cleanState() {
    jdbc.update("DELETE FROM llm.event_outbox");
    jdbc.update("DELETE FROM llm.deferred_evaluations");
    jdbc.update("DELETE FROM llm.evaluator_incidents");
  }

  @Test
  void aDeferredAttemptIncrementsTheCounterForItsReason() {
    evaluatorDown();
    double before = deferredCount("MODEL_UNAVAILABLE");

    EvaluationOutcome outcome = evaluateAsConsumer(closedAttempt());

    assertThat(outcome).isEqualTo(EvaluationOutcome.DEFERRED);
    assertThat(deferredCount("MODEL_UNAVAILABLE")).isEqualTo(before + 1.0);
  }

  @Test
  void aCleanDeploymentWithNoModelAssignedProducesModelUnavailableCounter() {
    evaluatorDown();
    double before = deferredCount("MODEL_UNAVAILABLE");

    evaluateAsConsumer(closedAttempt());
    evaluateAsConsumer(closedAttempt());

    assertThat(deferredCount("MODEL_UNAVAILABLE")).isEqualTo(before + 2.0);
  }

  @Test
  void aSuccessfulEvaluationIncrementsTheScoredCounter() {
    double before = scoredCount();

    EvaluationOutcome outcome = evaluateAsConsumer(closedAttempt());

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(scoredCount()).isEqualTo(before + 1.0);
  }

  private EvaluationOutcome evaluateAsConsumer(ClosedAttempt attempt) {
    return new TransactionTemplate(transactionManager)
        .execute(status -> evaluation.evaluate(attempt));
  }

  private ClosedAttempt closedAttempt() {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "recursion question");
    return new ClosedAttempt(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), transcript);
  }

  private void evaluatorDown() {
    jdbc.update(
        "UPDATE llm.function_model_config SET enabled = false WHERE function = 'evaluator'");
  }

  private double deferredCount(String reason) {
    try {
      return meters
          .counter(EvaluationMetrics.DEFERRED_COUNTER, "reason", reason)
          .count();
    } catch (Exception notFound) {
      return 0.0;
    }
  }

  private double scoredCount() {
    try {
      return meters
          .counter(EvaluationMetrics.ATTEMPTS_COUNTER, "result", "scored")
          .count();
    } catch (Exception notFound) {
      return 0.0;
    }
  }
}
