package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Un error inesperado al evaluar deja el intento en la cola de reintentos, deshace lo que la
 * evaluación dejó a medias y conserva el resto de la transacción del consumidor. */
class UnexpectedFailureQueueIT extends AbstractIntegrationIT {

  @Autowired private AttemptEvaluationGuard guard;
  @Autowired private PlatformTransactionManager transactions;

  private final UUID eventId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final String partialWrite = "partial-" + attemptId;
  private final AtomicBoolean evaluationRan = new AtomicBoolean();

  @Test
  void aFailureAfterAPartialWriteQueuesTheAttemptAndKeepsTheReservation() {
    consumerTransaction(
        () -> {
          evaluationRan.set(true);
          insertPartialWrite();
          throw new IllegalStateException("fallo inesperado");
        });

    assertThat(evaluationRan).isTrue();
    assertTheAttemptIsQueuedAndTheReservationSurvives();
    assertThat(partialWrites()).isZero();
  }

  @Test
  void aSqlErrorThatAbortsTheTransactionDoesNotPreventQueueingTheAttempt() {
    consumerTransaction(
        () -> {
          evaluationRan.set(true);
          jdbc.queryForList("select 1 from llm.table_that_does_not_exist");
        });

    assertThat(evaluationRan).isTrue();
    assertTheAttemptIsQueuedAndTheReservationSurvives();
  }

  @Test
  void anEvaluationThatSucceedsKeepsItsWritesAndQueuesNothing() {
    consumerTransaction(
        () -> {
          evaluationRan.set(true);
          insertPartialWrite();
        });

    assertThat(evaluationRan).isTrue();
    assertThat(partialWrites()).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.deferred_evaluations where attempt_id = ?",
                Integer.class,
                attemptId))
        .isZero();
  }

  private void insertPartialWrite() {
    jdbc.update(
        "insert into llm.event_dead_letter (source_topic, message_key, raw_value, reason)"
            + " values ('llm.events', null, ?, 'partial')",
        partialWrite);
  }

  private Integer partialWrites() {
    return jdbc.queryForObject(
        "select count(*) from llm.event_dead_letter where raw_value = ?",
        Integer.class,
        partialWrite);
  }

  private void consumerTransaction(Runnable evaluation) {
    ClosedAttempt attempt =
        new ClosedAttempt(
            attemptId,
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            new ObjectMapper().createArrayNode().add("hola"));
    new TransactionTemplate(transactions)
        .executeWithoutResult(
            status -> {
              jdbc.update(
                  "insert into llm.kafka_consumed_events (event_id, topic, event_type,"
                      + " consumer_group) values (?, 'llm.events', 'ATTEMPT_CLOSED', 'it-group')",
                  eventId);
              guard.run(attempt, evaluation);
            });
  }

  private void assertTheAttemptIsQueuedAndTheReservationSurvives() {
    Map<String, Object> queued =
        jdbc.queryForMap(
            "select state, last_reason, retry_count, transcript is not null as has_transcript"
                + " from llm.deferred_evaluations where attempt_id = ?",
            attemptId);
    assertThat(queued)
        .containsEntry("state", "DEFERRED")
        .containsEntry("last_reason", EvaluationOutcomeRecorder.UNEXPECTED_ERROR)
        .containsEntry("retry_count", 0)
        .containsEntry("has_transcript", true);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.kafka_consumed_events where event_id = ?",
                Integer.class,
                eventId))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.event_outbox where message_key = ?",
                Integer.class,
                attemptId.toString()))
        .isZero();
  }
}
