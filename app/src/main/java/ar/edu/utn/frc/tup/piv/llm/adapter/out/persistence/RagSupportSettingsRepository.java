package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia JDBC de la fila única de {@code rag_support_settings} (V51):
 * los parámetros de la política de respaldo del chat RAG que edita el ADMIN. */
@Repository
public class RagSupportSettingsRepository implements SupportPolicyPort {
  /** Columnas leídas por {@link #settings()}. */
  private static final String SELECT =
      "select min_score, top_k, min_chunks, updated_at, updated_by_user_id"
          + " from llm.rag_support_settings where id = 1";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public RagSupportSettingsRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @return la política vigente, leída en cada llamada (sin caché).
   * @throws IllegalStateException si la fila sembrada por V51 no existe */
  @Override
  public SupportPolicy current() {
    return settings().policy();
  }

  /** @return la política vigente junto con quién y cuándo la cambió.
   * @throws IllegalStateException si la fila sembrada por V51 no existe */
  public Settings settings() {
    return jdbc.query(SELECT, (rs, row) ->
            new Settings(
                new SupportPolicy(
                    rs.getDouble("min_score"), rs.getInt("top_k"), rs.getInt("min_chunks")),
                rs.getObject("updated_at", OffsetDateTime.class),
                rs.getObject("updated_by_user_id", UUID.class)))
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new IllegalStateException("Falta la configuración de respaldo del RAG (V51)"));
  }

  /** Reemplaza los parámetros, dejando registrado quién los cambió.
   * @param policy política ya validada por el dominio
   * @param actor identidad del ADMIN que la cambia */
  public void update(SupportPolicy policy, CallerIdentity actor) {
    jdbc.update(
        "update llm.rag_support_settings set min_score = ?, top_k = ?, min_chunks = ?,"
            + " updated_at = now(), updated_by_user_id = ? where id = 1",
        policy.minScore(),
        policy.topK(),
        policy.minChunks(),
        actor.delegatedUserId());
  }

  /** Baja el umbral solo si la fila sigue con los valores de la migración
   * (nadie la editó): lo usa el seed de laboratorio.
   * @param minScore umbral a aplicar
   * @return {@code true} si se aplicó */
  public boolean lowerThresholdIfNeverEdited(double minScore) {
    return jdbc.update(
            "update llm.rag_support_settings set min_score = ? where id = 1"
                + " and updated_by_user_id is null and min_score > ?",
            minScore,
            minScore)
        > 0;
  }

  /** @param policy parámetros vigentes
   * @param updatedAt último cambio
   * @param updatedBy ADMIN que hizo el último cambio, o {@code null} si son los
   *     valores de la migración */
  public record Settings(SupportPolicy policy, OffsetDateTime updatedAt, UUID updatedBy) { }
}
