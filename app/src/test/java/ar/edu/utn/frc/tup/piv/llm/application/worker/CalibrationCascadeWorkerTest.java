package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class CalibrationCascadeWorkerTest {
  @Test
  void returnsEmptyWhenQueueIsEmpty() {
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class))).thenReturn(List.of());
    assertThat(new CalibrationCascadeWorker(jdbc).processNext()).isEmpty();
  }

  @Test
  void completesOneTaskAndReturnsItsIdempotencyKey() {
    UUID taskId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class)))
        .thenAnswer(invocation -> {
          var mapper = invocation.getArgument(1, org.springframework.jdbc.core.RowMapper.class);
          var resultSet = mock(java.sql.ResultSet.class);
          when(resultSet.getObject(1, UUID.class)).thenReturn(taskId);
          when(resultSet.getObject(2, UUID.class)).thenReturn(key);
          return List.of(mapper.mapRow(resultSet, 0));
        });
    when(jdbc.update(anyString(), eq(taskId))).thenReturn(1);

    assertThat(new CalibrationCascadeWorker(jdbc).processNext()).contains(key);
  }

  @Test
  void doesNotReportAClaimThatWasAlreadyCompleted() {
    UUID taskId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class)))
        .thenAnswer(invocation -> {
          var mapper = invocation.getArgument(1, org.springframework.jdbc.core.RowMapper.class);
          var resultSet = mock(java.sql.ResultSet.class);
          when(resultSet.getObject(1, UUID.class)).thenReturn(taskId);
          when(resultSet.getObject(2, UUID.class)).thenReturn(key);
          return List.of(mapper.mapRow(resultSet, 0));
        });
    when(jdbc.update(anyString(), eq(taskId))).thenReturn(0);

    assertThat(new CalibrationCascadeWorker(jdbc).processNext()).isEmpty();
  }

  @Test
  void propagatesPersistenceFailureWithoutSilentlyDroppingWork() {
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class)))
        .thenThrow(new IllegalStateException("database unavailable"));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> new CalibrationCascadeWorker(jdbc).processNext())
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("database unavailable");
  }

}
