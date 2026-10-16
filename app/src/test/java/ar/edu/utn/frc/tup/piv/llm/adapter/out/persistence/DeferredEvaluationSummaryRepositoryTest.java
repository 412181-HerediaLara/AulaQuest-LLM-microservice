package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DeferredEvaluationSummary;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class DeferredEvaluationSummaryRepositoryTest {
  @Test
  void mapsAggregateSummaryForOneCohort() {
    var jdbc = mock(JdbcTemplate.class);
    var oldest = OffsetDateTime.parse("2026-10-06T10:00:00Z");
    var updated = OffsetDateTime.parse("2026-10-06T11:00:00Z");
    when(jdbc.queryForObject(anyString(), any(RowMapper.class), any()))
        .thenAnswer(
            invocation -> {
              RowMapper<DeferredEvaluationSummary> mapper = invocation.getArgument(1);
              ResultSet rs = mock(ResultSet.class);
              when(rs.getLong("pending_count")).thenReturn(3L);
              when(rs.getObject("oldest_pending_at", OffsetDateTime.class)).thenReturn(oldest);
              when(rs.getLong("retry_exhausted_count")).thenReturn(1L);
              when(rs.getObject("updated_at", OffsetDateTime.class)).thenReturn(updated);
              return mapper.mapRow(rs, 0);
            });
    var repository = new DeferredEvaluationSummaryRepository(jdbc);

    var result = repository.summarize(UUID.randomUUID());

    assertThat(result)
        .isEqualTo(new DeferredEvaluationSummary(3, oldest, 1, updated));
    assertThat(result.hasRetryExhausted()).isTrue();
  }
}
