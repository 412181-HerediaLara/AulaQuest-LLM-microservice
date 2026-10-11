package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** US #5002 (tarea #5027): el límite de reintentos de un intento diferido, contra la base real. */
class DeferredRetryLimitIT extends AbstractIntegrationIT {

  @Autowired private DeferredEvaluationRepository deferred;

  private final DeferredAttempt attempt =
      new DeferredAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode().add("hola"),
          null);

  @Test
  void aNewlyQueuedAttemptStoresTheConfiguredLimit() {
    deferred.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now());

    assertThat(row()).containsEntry("state", "DEFERRED").containsEntry("retry_count", 0);
    assertThat(row()).containsEntry("max_retries", 5);
  }

  /** Límite aceptado: un reenvío de un intento ya agotado le da un presupuesto nuevo. Es lo que
   * permite reprocesarlo a mano, y por eso el límite no es un tope duro frente a un reenvío. */
  @Test
  void resendingAnExhaustedAttemptRestartsItsCountWithTheCurrentLimit() {
    deferred.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now());
    jdbc.update(
        "update llm.deferred_evaluations set state = 'RETRY_EXHAUSTED', retry_count = 2,"
            + " max_retries = 2, transcript = null, next_retry_at = null where attempt_id = ?",
        attempt.attemptId());

    deferred.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now());

    assertThat(row())
        .containsEntry("state", "DEFERRED")
        .containsEntry("retry_count", 0)
        .containsEntry("max_retries", 5);
  }

  /** Una fila ya encolada conserva el límite con que entró: cambiar la propiedad no la alcanza. */
  @Test
  void aDuplicateOfAnOpenAttemptKeepsItsCountAndItsOwnLimit() {
    deferred.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now());
    jdbc.update(
        "update llm.deferred_evaluations set retry_count = 1, max_retries = 2 where attempt_id = ?",
        attempt.attemptId());

    deferred.enqueue(attempt, "INVALID_MODEL_RESPONSE", Instant.now());

    assertThat(row())
        .containsEntry("state", "DEFERRED")
        .containsEntry("retry_count", 1)
        .containsEntry("max_retries", 2)
        .containsEntry("last_reason", "INVALID_MODEL_RESPONSE");
  }

  private Map<String, Object> row() {
    return jdbc.queryForMap(
        "select state, retry_count, max_retries, last_reason from llm.deferred_evaluations"
            + " where attempt_id = ?",
        attempt.attemptId());
  }
}
