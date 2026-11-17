package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.Test;

class HotfixPricesV271CallbackTest {
  private final HotfixPricesV271Callback callback = new HotfixPricesV271Callback();
  private final Connection connection = mock(Connection.class);
  private final Configuration configuration = mock(Configuration.class);
  private final Context context = mock(Context.class);

  HotfixPricesV271CallbackTest() {
    when(context.getConnection()).thenReturn(connection);
    when(context.getConfiguration()).thenReturn(configuration);
    when(configuration.getTable()).thenReturn("flyway_schema_history");
    when(configuration.getSchemas()).thenReturn(new String[] {"llm"});
  }

  @Test
  void runsBeforeValidateAndBeforeMigrateOnly() {
    assertThat(callback.supports(Event.BEFORE_VALIDATE, null)).isTrue();
    assertThat(callback.supports(Event.BEFORE_MIGRATE, null)).isTrue();
    assertThat(callback.supports(Event.AFTER_MIGRATE, null)).isFalse();
    assertThat(callback.canHandleInTransaction(Event.BEFORE_MIGRATE, null)).isTrue();
    assertThat(callback.getCallbackName()).isEqualTo("hotfix-prices-v271");
  }

  @Test
  void withoutHistoryTableItDoesNotDeleteAnything() throws SQLException {
    PreparedStatement lookup = lookup(false);
    when(connection.prepareStatement("select to_regclass(?) is not null")).thenReturn(lookup);

    callback.handle(Event.BEFORE_VALIDATE, context);

    verify(lookup).setString(1, "\"llm\".\"flyway_schema_history\"");
    verify(connection, never()).prepareStatement(org.mockito.ArgumentMatchers.startsWith("delete"));
  }

  @Test
  void deletesOnlyTheHotfixRowOfTheDefaultSchema() throws SQLException {
    when(configuration.getDefaultSchema()).thenReturn("llm");
    PreparedStatement lookup = lookup(true);
    when(connection.prepareStatement("select to_regclass(?) is not null")).thenReturn(lookup);
    PreparedStatement delete = mock(PreparedStatement.class);
    when(delete.executeUpdate()).thenReturn(1);
    when(connection.prepareStatement(
        "delete from \"llm\".\"flyway_schema_history\" where version = ? and script = ? and success"))
        .thenReturn(delete);

    callback.handle(Event.BEFORE_VALIDATE, context);

    verify(delete).setString(1, "271");
    verify(delete).setString(2, "V271__ai_model_price_production_models.sql");
  }

  @Test
  void aDatabaseErrorStopsTheMigrationWithAClearMessage() throws SQLException {
    when(connection.prepareStatement(anyString())).thenThrow(new SQLException("boom"));

    assertThatThrownBy(() -> callback.handle(Event.BEFORE_VALIDATE, context))
        .isInstanceOf(FlywayException.class).hasMessageContaining("historial de Flyway");
  }

  @Test
  void aFailedDeleteStopsTheMigration() throws SQLException {
    PreparedStatement lookup = lookup(true);
    when(connection.prepareStatement("select to_regclass(?) is not null")).thenReturn(lookup);
    when(connection.prepareStatement(org.mockito.ArgumentMatchers.startsWith("delete")))
        .thenThrow(new SQLException("boom"));

    assertThatThrownBy(() -> callback.handle(Event.BEFORE_MIGRATE, context))
        .isInstanceOf(FlywayException.class).hasMessageContaining("V271 de precios");
  }

  @Test
  void withoutSchemaItUsesTheBareTableName() throws SQLException {
    when(configuration.getSchemas()).thenReturn(new String[0]);
    PreparedStatement lookup = lookup(false);
    when(connection.prepareStatement("select to_regclass(?) is not null")).thenReturn(lookup);

    callback.handle(Event.BEFORE_VALIDATE, context);

    verify(lookup).setString(1, "\"flyway_schema_history\"");
  }

  private static PreparedStatement lookup(boolean exists) throws SQLException {
    PreparedStatement statement = mock(PreparedStatement.class);
    ResultSet rs = mock(ResultSet.class);
    when(statement.executeQuery()).thenReturn(rs);
    when(rs.next()).thenReturn(true);
    when(rs.getBoolean(1)).thenReturn(exists);
    return statement;
  }
}
