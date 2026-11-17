package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Producción aplicó los precios como V271 desde un hotfix; en develop la
 * V271 es del cuaderno y los precios son la V277. Antes de validar quita del
 * historial solo esa fila (por su script exacto): los precios quedan, Flyway
 * aplica V271 a V278 en orden y la V277 no duplica nada (NOT EXISTS). En
 * cualquier otra base no encuentra la fila y no hace nada. */
@Component
public class HotfixPricesV271Callback implements Callback {
  /** Versión que el hotfix usó para los precios. */
  static final String HOTFIX_VERSION = "271";
  /** Script exacto del hotfix: no se confunde con la V271 del cuaderno. */
  static final String HOTFIX_SCRIPT =
      "V271__ai_model_price_production_models.sql";

  /** Deja constancia cuando corrige el historial (pasa una sola vez). */
  private static final Logger LOG =
      LoggerFactory.getLogger(HotfixPricesV271Callback.class);

  /** Versión de la fila que se quita. */
  private final String version;
  /** Script de la fila que se quita. */
  private final String script;

  /** Busca la V271 de precios del hotfix de producción. */
  public HotfixPricesV271Callback() {
    this.version = HOTFIX_VERSION;
    this.script = HOTFIX_SCRIPT;
  }

  /** @param event evento de Flyway
   * @param context contexto del evento
   * @return {@code true} antes de validar y antes de migrar */
  @Override
  public boolean supports(Event event, Context context) {
    return event == Event.BEFORE_VALIDATE || event == Event.BEFORE_MIGRATE;
  }

  /** @param event evento de Flyway
   * @param context contexto del evento
   * @return siempre {@code true}: una sola sentencia, idempotente */
  @Override
  public boolean canHandleInTransaction(Event event, Context context) {
    return true;
  }

  /** @param event evento de Flyway
   * @param context contexto con la conexión y la configuración
   * @throws FlywayException si no puede leer o corregir el historial */
  @Override
  public void handle(Event event, Context context) {
    String table = historyTable(context);
    // La conexión es de Flyway: se usa sin cerrarla.
    if (exists(context.getConnection(), table)
        && removeHotfixRow(context.getConnection(), table) > 0) {
      LOG.warn("Historial de Flyway: se quitó la V271 de precios del hotfix"
          + " ({}); la V277 la reemplaza sin duplicar precios.", script);
    }
  }

  /** @return nombre del callback en los logs de Flyway */
  @Override
  public String getCallbackName() {
    return "hotfix-prices-v271";
  }

  private int removeHotfixRow(Connection connection, String table) {
    try (PreparedStatement statement = connection.prepareStatement("delete from "
        + table + " where version = ? and script = ? and success")) {
      statement.setString(1, version);
      statement.setString(2, script);
      return statement.executeUpdate();
    } catch (SQLException error) {
      throw new FlywayException(
          "No se pudo corregir la V271 de precios del historial de Flyway", error);
    }
  }

  private static String historyTable(Context context) {
    var configuration = context.getConfiguration();
    String schema = configuration.getDefaultSchema();
    if (schema == null && configuration.getSchemas().length > 0) {
      schema = configuration.getSchemas()[0];
    }
    String table = quote(configuration.getTable());
    return schema == null ? table : quote(schema) + "." + table;
  }

  private static String quote(String identifier) {
    return '"' + identifier.replace("\"", "\"\"") + '"';
  }

  private static boolean exists(Connection connection, String table) {
    try (PreparedStatement statement =
        connection.prepareStatement("select to_regclass(?) is not null")) {
      statement.setString(1, table);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next() && rs.getBoolean(1);
      }
    } catch (SQLException error) {
      throw new FlywayException("No se pudo leer el historial de Flyway", error);
    }
  }
}
