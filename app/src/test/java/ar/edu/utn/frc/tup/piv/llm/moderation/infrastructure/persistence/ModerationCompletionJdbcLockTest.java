package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Broken advisory-lock operations must release their dedicated session. */
class ModerationCompletionJdbcLockTest {
  @Test
  void failedAcquisitionClosesTheConnection() throws Exception {
    DataSource source = mock(DataSource.class);
    Connection connection = mock(Connection.class);
    when(source.getConnection()).thenReturn(connection);
    when(connection.prepareStatement(anyString())).thenThrow(new SQLException("sentinel secret"));
    assertThatThrownBy(() -> new ModerationCompletionJdbcLock(source).tryAcquire("provider"))
        .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("sentinel secret");
    verify(connection).close();
  }

  @Test
  void failedUnlockAbortsTheSessionBeforeReturningItToThePool() throws Exception {
    DataSource source = mock(DataSource.class);
    Connection connection = mock(Connection.class);
    PreparedStatement statement = mock(PreparedStatement.class);
    ResultSet result = mock(ResultSet.class);
    when(source.getConnection()).thenReturn(connection);
    when(connection.prepareStatement(anyString())).thenReturn(statement).thenThrow(new SQLException("secret"));
    when(statement.executeQuery()).thenReturn(result);
    when(result.next()).thenReturn(true);
    when(result.getBoolean(1)).thenReturn(true);
    var held = new ModerationCompletionJdbcLock(source).tryAcquire("provider").orElseThrow();
    held.close();
    var order = org.mockito.Mockito.inOrder(connection);
    order.verify(connection).abort(any());
    order.verify(connection).close();
  }
}
