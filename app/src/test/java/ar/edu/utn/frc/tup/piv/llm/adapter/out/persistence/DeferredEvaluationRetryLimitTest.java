package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Límite configurable de reintentos de un intento diferido (US #5002, tarea #5027). */
class DeferredEvaluationRetryLimitTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

  @Test
  void aQueuedAttemptGetsTheConfiguredLimit() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
        .thenReturn(java.util.List.of(new DeferredEvaluationRepository.DeferredRetryPolicy(
            3, Duration.ofMinutes(5), Duration.ofHours(4))));
    var repository = new DeferredEvaluationRepository(jdbc, mapper, new FixedOrganizationScope());
    var attempt =
        new DeferredAttempt(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            mapper.createArrayNode(),
            null);

    // El upsert real escribe una fila; con 0 el repositorio corta (fila de otra organización).
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    repository.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now());

    var sql = ArgumentCaptor.forClass(String.class);
    var args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc, times(2)).update(sql.capture(), args.capture());
    assertThat(sql.getAllValues().getFirst()).contains("max_retries");
    assertThat(args.getAllValues().getFirst()).contains(3);
  }

  @Test
  void aQueuedAttemptStoresItsChallengeToRevalidateTheCalibrationOnRetry() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
        .thenReturn(java.util.List.of(new DeferredEvaluationRepository.DeferredRetryPolicy(
            3, Duration.ofMinutes(5), Duration.ofHours(4))));
    var repository = new DeferredEvaluationRepository(jdbc, mapper, new FixedOrganizationScope());
    var challengeId = UUID.randomUUID();
    var attempt =
        new DeferredAttempt(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            challengeId,
            mapper.createArrayNode(),
            null);

    // El upsert real escribe una fila; con 0 el repositorio corta (fila de otra organización).
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
    repository.enqueue(attempt, "MODEL_UNAVAILABLE", Instant.now());

    var sql = ArgumentCaptor.forClass(String.class);
    var args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc, times(2)).update(sql.capture(), args.capture());
    assertThat(sql.getAllValues().getFirst()).contains("challenge_id");
    assertThat(args.getAllValues().getFirst()).contains(challengeId);
  }

  @Test
  void policyComesFromTheDatabaseInsteadOfAPropertyDefault() {
    when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
        .thenReturn(java.util.List.of(new DeferredEvaluationRepository.DeferredRetryPolicy(
            3, Duration.ofMinutes(5), Duration.ofHours(4))));
    var repository = new DeferredEvaluationRepository(jdbc, mapper, new FixedOrganizationScope());

    assertThat(repository.currentPolicy().maxRetries()).isEqualTo(3);
  }
}
