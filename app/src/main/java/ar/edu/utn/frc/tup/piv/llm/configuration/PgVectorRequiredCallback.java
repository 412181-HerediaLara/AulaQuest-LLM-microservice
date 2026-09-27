package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.stereotype.Component;

/** pgvector es obligatorio (RAG, V28): antes de migrar verifica que PostgreSQL
 * ofrezca la extensión {@code vector} y, si no, corta el arranque con un
 * mensaje claro, sin tocar la base. Sin este chequeo el servicio también se
 * detiene, pero con un error de migración difícil de interpretar. */
@Component
public class PgVectorRequiredCallback implements Callback {
  /** Mensaje de arranque rechazado cuando la base no tiene pgvector. */
  static final String MISSING_PGVECTOR =
      "llm-service requiere PostgreSQL con la extensión pgvector (RAG). La base configurada no la"
          + " ofrece (p. ej. postgres:16-alpine): usar la imagen pgvector/pgvector:pg16.";

  /** Extensión de PostgreSQL que el servicio exige. */
  private final String requiredExtension;

  /** Exige la extensión {@code vector} (pgvector). */
  public PgVectorRequiredCallback() {
    this.requiredExtension = "vector";
  }

  /** @param event evento de Flyway
   * @param context contexto del evento
   * @return {@code true} solo antes de migrar */
  @Override
  public boolean supports(Event event, Context context) {
    return event == Event.BEFORE_MIGRATE;
  }

  /** @param event evento de Flyway
   * @param context contexto del evento
   * @return siempre {@code true}: solo consulta el catálogo */
  @Override
  public boolean canHandleInTransaction(Event event, Context context) {
    return true;
  }

  /** @param event evento de Flyway ({@code beforeMigrate})
   * @param context contexto con la conexión de la migración
   * @throws FlywayException si PostgreSQL no ofrece la extensión vector */
  @Override
  public void handle(Event event, Context context) {
    // La conexión es de Flyway: se usa sin cerrarla.
    if (!extensionAvailable(context.getConnection())) {
      throw new FlywayException(MISSING_PGVECTOR);
    }
  }

  /** @return nombre del callback en los logs de Flyway */
  @Override
  public String getCallbackName() {
    return "pgvector-required";
  }

  private boolean extensionAvailable(Connection connection) {
    try (PreparedStatement statement =
        connection.prepareStatement("select 1 from pg_available_extensions where name = ?")) {
      statement.setString(1, requiredExtension);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next();
      }
    } catch (SQLException error) {
      throw new FlywayException("No se pudo verificar la extensión pgvector", error);
    }
  }
}
