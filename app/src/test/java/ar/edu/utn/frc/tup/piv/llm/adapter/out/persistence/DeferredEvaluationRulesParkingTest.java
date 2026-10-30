package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.support.FixedOrganizationScope;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

/** C2: los cursos que esperan al motor de reglas se leen por páginas en orden
 * de id, para que el despertador los revise a todos. El SQL real lo ejercita
 * {@code RulesEngineParkingIT}. */
class DeferredEvaluationRulesParkingTest {
  private static final String REASON = "RULES_ENGINE_PENDING";

  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final DeferredEvaluationRepository repository =
      new DeferredEvaluationRepository(jdbc, new ObjectMapper(), new FixedOrganizationScope());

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
  void closingACourseWithoutAiCompletesOnlyItsParkedRowsAndPurgesTheTranscript() {
    UUID course = UUID.randomUUID();
    UUID closed = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(course), eq(REASON)))
        .thenReturn(List.of(closed));

    assertThat(repository.completeParked(course, REASON)).containsExactly(closed);

    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).queryForList(sql.capture(), eq(UUID.class), eq(course), eq(REASON));
    assertThat(sql.getValue())
        .contains("state = 'COMPLETED'")
        .contains("transcript = null")
        .contains("state = 'DEFERRED'")
        .contains("next_retry_at is null")
        .contains("last_reason = ?")
        .contains("returning attempt_id");
  }

  @Test
  void withoutACursorTheFirstPageStartsFromTheBeginning() {
    UUID first = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(REASON), isNull(), isNull(), eq(3)))
        .thenReturn(List.of(first));

    assertThat(repository.parkedCohortsAfter(REASON, null, 3)).containsExactly(first);
  }
}
