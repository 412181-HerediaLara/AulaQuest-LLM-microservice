package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

/** La espera por la bolsa del curso en la cola de diferidos (US #7901): estaciona sin próxima
 * fecha, no cobra reintentos y se despierta por curso y motivo. El SQL real lo ejercita
 * {@code CourseBudgetDeferralIT}. */
class DeferredEvaluationBudgetParkingTest {
  private static final String REASON = "COURSE_BUDGET_EXHAUSTED";

  private final ObjectMapper mapper = new ObjectMapper();
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final DeferredEvaluationRepository repository =
      new DeferredEvaluationRepository(jdbc, mapper);

  private void currentPolicyAllowsFiveRetries() {
    when(jdbc.queryForObject(anyString(), any(org.springframework.jdbc.core.RowMapper.class)))
        .thenReturn(
            new DeferredEvaluationRepository.DeferredRetryPolicy(
                5, java.time.Duration.ofMinutes(5), java.time.Duration.ofHours(4)));
  }

  @Test
  void aParkedAttemptHasNoNextRetryAndAReclaimedOneKeepsItsRetriesUncharged() {
    var attempt =
        new DeferredAttempt(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            mapper.createArrayNode(),
            null);

    currentPolicyAllowsFiveRetries();

    repository.park(attempt, REASON);

    var sql = ArgumentCaptor.forClass(String.class);
    var args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), args.capture());
    assertThat(sql.getValue())
        .contains("'DEFERRED', ?, null, null, ?)")
        .contains("next_retry_at = null")
        .contains("next_attempt_at = null")
        .contains("lease_until = null")
        .contains("when deferred_evaluations.state = 'RUNNING'")
        .contains("greatest(deferred_evaluations.retry_count - 1, 0)");
    assertThat(args.getValue()).contains(attempt.attemptId(), REASON).endsWith(5);
  }

  @Test
  void theWaitingCoursesAreReadByReasonAndBoundedByTheLimit() {
    UUID course = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(REASON), eq(7))).thenReturn(List.of(course));

    assertThat(repository.parkedCohorts(REASON, 7)).containsExactly(course);

    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).queryForList(sql.capture(), eq(UUID.class), eq(REASON), eq(7));
    assertThat(sql.getValue())
        .contains("state = 'DEFERRED' and next_retry_at is null and next_attempt_at is null")
        .contains("last_reason = ?");
  }

  @Test
  void theParkedCoursesArePagedInIdOrderAfterTheLastOneRead() {
    UUID after = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(REASON), eq(after), eq(after), eq(7)))
        .thenReturn(List.of(next));

    assertThat(repository.parkedCohortsAfter(REASON, after, 7)).containsExactly(next);

    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc)
        .queryForList(sql.capture(), eq(UUID.class), eq(REASON), eq(after), eq(after), eq(7));
    assertThat(sql.getValue())
        .contains("last_reason = ?")
        .contains("course_cohort_id > cast(? as uuid)")
        .contains("order by course_cohort_id");
  }

  @Test
  void wakingACourseOnlyTouchesItsParkedRowsWithThatReason() {
    UUID course = UUID.randomUUID();
    when(jdbc.update(anyString(), any(Object[].class))).thenReturn(2);

    assertThat(repository.wakeParked(course, REASON)).isEqualTo(2);

    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).update(sql.capture(), eq(course), eq(REASON));
    assertThat(sql.getValue())
        .contains("set next_retry_at = now(), next_attempt_at = now()")
        .contains("course_cohort_id = ?")
        .contains("next_retry_at is null and next_attempt_at is null and last_reason = ?");
  }

  @Test
  void theClaimTakesTheDueRowsInArrivalOrderWhenTheyBecomeDueTogether() {
    when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), eq(10), eq(600L)))
        .thenReturn(List.of());

    repository.claimDueRetries(10, java.time.Duration.ofMinutes(10));

    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).query(sql.capture(), any(org.springframework.jdbc.core.RowMapper.class), eq(10), eq(600L));
    assertThat(sql.getValue())
        .contains("order by coalesce(next_attempt_at, next_retry_at), created_at");
  }
}
