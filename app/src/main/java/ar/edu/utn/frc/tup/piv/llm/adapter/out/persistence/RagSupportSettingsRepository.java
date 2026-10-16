package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagSupportSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia JDBC de la fila única de {@code rag_support_settings} (V56):
 * los parámetros de la política de respaldo del chat RAG que edita el ADMIN. */
@Repository
public class RagSupportSettingsRepository implements SupportPolicyPort, RagSupportSettingsPort {
  /** Columnas leídas por {@link #settings()}. */
  private static final String SELECT =
      "select min_score, top_k, min_chunks, exclude_suspect_chunks, updated_at,"
          + " updated_by_user_id"
          + " from llm.rag_support_settings where id = 1";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public RagSupportSettingsRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @return la política vigente, leída en cada llamada (sin caché).
   * @throws IllegalStateException si la fila sembrada por V56 no existe */
  @Override
  public SupportPolicy current() {
    return settings().policy();
  }

  /** @return la política vigente junto con quién y cuándo la cambió.
   * @throws IllegalStateException si la fila sembrada por V56 no existe */
  @Override
  public RagSupportSettings settings() {
    return jdbc.query(SELECT, (rs, row) ->
            new RagSupportSettings(
                new SupportPolicy(
                    rs.getDouble("min_score"), rs.getInt("top_k"), rs.getInt("min_chunks")),
                rs.getBoolean("exclude_suspect_chunks"),
                rs.getObject("updated_at", OffsetDateTime.class),
                rs.getObject("updated_by_user_id", UUID.class)))
        .stream()
        .findFirst()
        .orElseThrow(
            () -> new IllegalStateException("Falta la configuración de respaldo del RAG (V56)"));
  }

  /** @return si los fragmentos marcados quedan fuera del contexto (#3960) */
  @Override
  public boolean excludeSuspectChunks() {
    return settings().excludeSuspectChunks();
  }

  /** Reemplaza los parámetros, dejando registrado quién los cambió.
   * @param policy política ya validada por el dominio
   * @param excludeSuspectChunks si se excluyen del contexto los fragmentos marcados
   * @param actor identidad del ADMIN que la cambia */
  @Override
  public void update(SupportPolicy policy, boolean excludeSuspectChunks, CallerIdentity actor) {
    jdbc.update(
        "update llm.rag_support_settings set min_score = ?, top_k = ?, min_chunks = ?,"
            + " exclude_suspect_chunks = ?, updated_at = now(), updated_by_user_id = ? where id = 1",
        policy.minScore(),
        policy.topK(),
        policy.minChunks(),
        excludeSuspectChunks,
        actor.delegatedUserId());
  }

  /** Baja el umbral y alinea min_chunks solo si nadie editó la fila y
   * alguno de los dos está por encima del objetivo: lo usa el seed de
   * laboratorio.
   * @param minScore umbral a aplicar
   * @param minChunks fragmentos a exigir
   * @return {@code true} si se aplicó */
  public boolean lowerThresholdIfNeverEdited(double minScore, int minChunks) {
    return jdbc.update(
            "update llm.rag_support_settings set min_score = ?, min_chunks = ? where id = 1"
                + " and updated_by_user_id is null and (min_score > ? or min_chunks > ?)",
            minScore,
            minChunks,
            minScore,
            minChunks)
        > 0;
  }
}
