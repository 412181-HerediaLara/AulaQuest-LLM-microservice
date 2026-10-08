package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

class AttemptEvaluationGuardTest {

  private final AttemptEvaluationService evaluation = mock(AttemptEvaluationService.class);
  private final DataSource dataSource = mock(DataSource.class);
  private final Connection connection = mock(Connection.class);
  private final Savepoint savepoint = mock(Savepoint.class);
  private final AttemptEvaluationGuard guard =
      new AttemptEvaluationGuard(evaluation, new JdbcTemplate(dataSource));
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          new ObjectMapper().createArrayNode());

  AttemptEvaluationGuardTest() throws SQLException {
    when(dataSource.getConnection()).thenReturn(connection);
    when(connection.setSavepoint()).thenReturn(savepoint);
  }

  @Test
  void workThatSucceedsReleasesTheSavepointAndQueuesNothing() throws SQLException {
    var ran = new AtomicBoolean();

    guard.run(attempt, () -> ran.set(true));

    assertThat(ran).isTrue();
    var order = inOrder(connection);
    order.verify(connection).setSavepoint();
    order.verify(connection).releaseSavepoint(savepoint);
    verify(connection, never()).rollback(any(Savepoint.class));
    verify(evaluation, never()).deferAfterUnexpectedFailure(any());
  }

  @Test
  void workThatFailsRollsBackToTheSavepointAndQueuesTheAttemptWithoutRethrowing()
      throws SQLException {
    guard.run(
        attempt,
        () -> {
          throw new IllegalStateException("DB error");
        });

    verify(connection).rollback(savepoint);
    verify(connection, never()).releaseSavepoint(any());
    verify(evaluation).deferAfterUnexpectedFailure(attempt);
  }

  @Test
  void ifTheAttemptCannotBeQueuedTheFailureIsNotSwallowed() {
    doThrow(new IllegalStateException("queue down"))
        .when(evaluation)
        .deferAfterUnexpectedFailure(any());

    assertThatThrownBy(
            () ->
                guard.run(
                    attempt,
                    () -> {
                      throw new IllegalStateException("DB error");
                    }))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("queue down");
  }

  @Test
  void ifTheSavepointCannotBeCreatedTheWorkDoesNotRunAndTheErrorPropagates() throws SQLException {
    when(connection.setSavepoint()).thenThrow(new SQLException("sin transacción"));
    var ran = new AtomicBoolean();

    assertThatThrownBy(() -> guard.run(attempt, () -> ran.set(true)))
        .isInstanceOf(DataAccessException.class)
        .hasCauseInstanceOf(SQLException.class);

    assertThat(ran).isFalse();
    verify(evaluation, never()).deferAfterUnexpectedFailure(any());
  }
}
