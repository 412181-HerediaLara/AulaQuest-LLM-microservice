package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** EP-08 / H07-04: últimas decisiones para la consola (solo perfil demo). Una
 * fila por decisión guardada: un PENDING resuelto aparece dos veces, la final
 * apuntando al PENDING con supersedes_id; a igual fecha, la final va primero.
 * Expone message_id como idempotency_key (así lo llama el contrato 1.2.0). Sin
 * filtro por curso (lo define G02). Nunca lee el texto del alumno (E-7). */
@Repository
@Profile("demo")
public class ModerationDecisionHistoryQuery {

  /** Máximo de filas por consulta. */
  static final int MAX_LIMIT = 100;

  /** Consulta del historial, la más nueva primero. */
  private static final String RECENT_SQL =
      """
      SELECT id, message_id, decision, severity, classifier_used, latency_ms, supersedes_id, created_at
      FROM llm.moderation_decisions
      ORDER BY created_at DESC, (supersedes_id IS NOT NULL) DESC, id
      LIMIT ?
      """;

  /** Acceso JDBC a la tabla de decisiones. */
  private final JdbcTemplate jdbcTemplate;

  /** @param jdbcTemplateParam acceso JDBC a la tabla de decisiones */
  public ModerationDecisionHistoryQuery(JdbcTemplate jdbcTemplateParam) {
    this.jdbcTemplate = jdbcTemplateParam;
  }

  /** No pensado para extensión.
   * @param limit filas pedidas (se acota entre 1 y {@value #MAX_LIMIT})
   * @return las últimas decisiones, la más nueva primero */
  public List<Row> recent(int limit) {
    return jdbcTemplate.query(
        RECENT_SQL,
        (rs, n) ->
            new Row(
                rs.getObject("id", UUID.class),
                rs.getString("message_id"),
                new Verdict(
                    rs.getString("decision"),
                    rs.getString("severity"),
                    rs.getString("classifier_used"),
                    rs.getLong("latency_ms")),
                rs.getObject("supersedes_id", UUID.class),
                rs.getTimestamp("created_at").toInstant()),
        Math.clamp(limit, 1, MAX_LIMIT));
  }

  /** @param decision ALLOW, BLOCK o PENDING
   * @param severity BAJA/MEDIA/ALTA, o null
   * @param classifierUsed proveedor que decidió
   * @param latencyMs latencia, en ms */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Verdict(
      @JsonProperty("decision") String decision,
      @JsonProperty("severity") String severity,
      @JsonProperty("classifier_used") String classifierUsed,
      @JsonProperty("latency_ms") long latencyMs) { }

  /** @param id id de la fila
   * @param idempotencyKey clave de idempotencia del mensaje
   * @param verdict decisión, severidad, proveedor y latencia
   * @param supersedesId id del PENDING que reemplaza, o null
   * @param createdAt momento en que se guardó */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Row(
      @JsonProperty("id") UUID id,
      @JsonProperty("idempotency_key") String idempotencyKey,
      @JsonUnwrapped Verdict verdict,
      @JsonProperty("supersedes_id") UUID supersedesId,
      @JsonProperty("created_at") Instant createdAt) { }
}
