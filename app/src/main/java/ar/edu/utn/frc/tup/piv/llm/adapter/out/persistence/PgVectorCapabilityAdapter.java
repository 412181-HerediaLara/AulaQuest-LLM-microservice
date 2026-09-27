package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagCapabilityPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Resuelve si RAG está disponible mirando la base ya migrada (extensión
 * pgvector en {@code llm} y columna {@code rag_chunks.embedding}) y
 * {@code llm.rag.enabled}. Se evalúa una vez, con todos los singletons creados
 * (Flyway ya migró); con {@code llm.rag.enabled=true} y la base sin soporte, el
 * servicio no arranca. */
@Component
public class PgVectorCapabilityAdapter implements RagCapabilityPort, SmartInitializingSingleton {
  /** Logger del estado de RAG al arrancar. */
  private static final Logger LOG = LoggerFactory.getLogger(PgVectorCapabilityAdapter.class);

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Modo configurado en {@code llm.rag.enabled}. */
  private final Mode configuredMode;
  /** Estado resuelto; {@code null} hasta la primera evaluación. */
  private volatile State state;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param modeParam valor de {@code llm.rag.enabled} (auto, true o false) */
  public PgVectorCapabilityAdapter(
      JdbcTemplate jdbcParam, @Value("${llm.rag.enabled:auto}") String modeParam) {
    this.jdbc = jdbcParam;
    this.configuredMode = Mode.parse(modeParam);
  }

  /** Evalúa el estado al terminar de crear los singletons y aborta el arranque
   * si RAG es exigido pero la base no lo soporta. */
  @Override
  public void afterSingletonsInstantiated() {
    State resolved = resolve();
    if (resolved.enabled()) {
      LOG.info("RAG habilitado (llm.rag.enabled={}).", modeName());
      return;
    }
    if (configuredMode == Mode.TRUE) {
      throw new IllegalStateException(
          "llm.rag.enabled=true pero RAG no está disponible: " + resolved.reason());
    }
    LOG.warn("RAG deshabilitado (llm.rag.enabled={}): {}", modeName(), resolved.reason());
  }

  /** @return {@code true} si la búsqueda vectorial puede usarse */
  @Override
  public boolean enabled() {
    return resolve().enabled();
  }

  /** @return motivo legible del estado actual (vacío si está habilitado) */
  @Override
  public String reason() {
    return resolve().reason();
  }

  /** @return modo configurado en {@code llm.rag.enabled} */
  @Override
  public Mode mode() {
    return configuredMode;
  }

  private State resolve() {
    State current = state;
    if (current == null) {
      current = evaluate();
      state = current;
    }
    return current;
  }

  private State evaluate() {
    if (configuredMode == Mode.FALSE) {
      return new State(false, "RAG deshabilitado por configuración (llm.rag.enabled=false).");
    }
    return jdbc.execute(
        (ConnectionCallback<State>)
            connection -> {
              if (PgVectorSchema.embeddingColumnReady(connection, PgVectorSchema.SCHEMA)) {
                return new State(true, "");
              }
              if (PgVectorSchema.vectorAvailable(connection)) {
                return new State(
                    false,
                    "La extensión vector está disponible pero no quedó instalada en el esquema "
                        + PgVectorSchema.SCHEMA
                        + " con la columna rag_chunks.embedding (ver el WARN de"
                        + " PgVectorSchemaCallback al migrar).");
              }
              return new State(
                  false,
                  "PostgreSQL no tiene la extensión pgvector (p. ej. postgres:16-alpine); usar"
                      + " pgvector/pgvector:pg16 para habilitar RAG.");
            });
  }

  private String modeName() {
    return configuredMode.name().toLowerCase(java.util.Locale.ROOT);
  }

  /** Estado resuelto de RAG.
   * @param enabled si la búsqueda vectorial puede usarse
   * @param reason motivo legible cuando está deshabilitado */
  private record State(boolean enabled, String reason) { }
}
