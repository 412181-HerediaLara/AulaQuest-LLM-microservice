package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

/** Límite configurable de reintentos de un intento diferido (US #5002, tarea #5027). */
class DeferredEvaluationRetryLimitTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

  @Test
  void aQueuedAttemptGetsTheConfiguredLimit() {
    var repository = new DeferredEvaluationRepository(jdbc, mapper, 3);
    var attempt =
        new DeferredAttempt(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            mapper.createArrayNode(),
            null);

    repository.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now());

    var sql = ArgumentCaptor.forClass(String.class);
    var args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), args.capture());
    assertThat(sql.getValue()).contains("max_retries");
    assertThat(args.getValue()[args.getValue().length - 1]).isEqualTo(3);
  }

  @Test
  void aQueuedAttemptStoresItsChallengeToRevalidateTheCalibrationOnRetry() {
    var repository = new DeferredEvaluationRepository(jdbc, mapper, 3);
    var challengeId = UUID.randomUUID();
    var attempt =
        new DeferredAttempt(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            challengeId,
            mapper.createArrayNode(),
            null);

    repository.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now());

    var sql = ArgumentCaptor.forClass(String.class);
    var args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), args.capture());
    assertThat(sql.getValue()).contains("challenge_id");
    assertThat(args.getValue()).contains(challengeId);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, -1})
  void aNonPositiveLimitIsRejectedNamingTheProperty(int limit) {
    assertThatThrownBy(() -> new DeferredEvaluationRepository(jdbc, mapper, limit))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.evaluation.deferred-retry.max-retries=" + limit);
  }
}
