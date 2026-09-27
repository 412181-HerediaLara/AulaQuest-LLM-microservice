package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorSchema;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagCapabilityPort;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.Optional;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Después de migrar, completa la parte vectorial del RAG (extensión,
 * {@code rag_chunks.embedding} e índice HNSW) si la base tiene pgvector y
 * todavía no la tiene: es lo que la variante de V28 sin pgvector omitió. Es
 * idempotente y corre en cada arranque, así una base que incorpora pgvector
 * habilita RAG con solo reiniciar el servicio. Si no puede (sin extensión o
 * sin permisos), deja un WARN y no bloquea el arranque. */
@Component
public class PgVectorSchemaCallback implements Callback {
  /** Logger del resultado de completar el esquema vectorial. */
  private static final Logger LOG = LoggerFactory.getLogger(PgVectorSchemaCallback.class);

  /** Modo configurado en {@code llm.rag.enabled}. */
  private final RagCapabilityPort.Mode mode;

  /** @param modeParam valor de {@code llm.rag.enabled} (auto, true o false) */
  public PgVectorSchemaCallback(@Value("${llm.rag.enabled:auto}") String modeParam) {
    this.mode = RagCapabilityPort.Mode.parse(modeParam);
  }

  /** @param event evento de Flyway
   * @param context contexto del evento
   * @return {@code true} solo para {@code afterMigrate}, salvo con RAG
   *     apagado por configuración */
  @Override
  public boolean supports(Event event, Context context) {
    return event == Event.AFTER_MIGRATE && mode != RagCapabilityPort.Mode.FALSE;
  }

  /** @param event evento de Flyway
   * @param context contexto del evento
   * @return siempre {@code true}: usa un savepoint si hay transacción abierta */
  @Override
  public boolean canHandleInTransaction(Event event, Context context) {
    return true;
  }

  /** @param event evento de Flyway ({@code afterMigrate})
   * @param context contexto con la conexión de la migración */
  @Override
  public void handle(Event event, Context context) {
    String schema =
        Optional.ofNullable(context.getConfiguration().getDefaultSchema())
            .orElse(PgVectorSchema.SCHEMA);
    // La conexión es de Flyway: se usa sin cerrarla.
    completeVectorSchema(context.getConnection(), schema);
  }

  /** @return nombre del callback en los logs de Flyway */
  @Override
  public String getCallbackName() {
    return "pgvector-schema";
  }

  private static void completeVectorSchema(Connection connection, String schema) {
    try {
      if (PgVectorSchema.embeddingColumnReady(connection, schema)) {
        return;
      }
      if (!PgVectorSchema.vectorAvailable(connection)) {
        LOG.warn(
            "RAG deshabilitado: PostgreSQL no ofrece la extensión pgvector. Se habilita solo al"
                + " reiniciar con una base que la tenga (p. ej. pgvector/pgvector:pg16).");
        return;
      }
      installGuarded(connection, schema);
    } catch (SQLException error) {
      throw new IllegalStateException("No se pudo inspeccionar el esquema vectorial", error);
    }
  }

  private static void installGuarded(Connection connection, String schema) throws SQLException {
    Savepoint savepoint = connection.getAutoCommit() ? null : connection.setSavepoint();
    try {
      PgVectorSchema.install(connection, schema);
      if (savepoint != null) {
        connection.releaseSavepoint(savepoint);
      }
      LOG.info("Esquema vectorial de RAG completado (extensión, columna e índice HNSW).");
    } catch (SQLException error) {
      if (savepoint != null) {
        connection.rollback(savepoint);
      }
      LOG.warn(
          "RAG deshabilitado: pgvector está disponible pero no se pudo completar el esquema"
              + " vectorial ({}). Revisar permisos para CREATE EXTENSION.",
          error.getMessage());
    }
  }
}
