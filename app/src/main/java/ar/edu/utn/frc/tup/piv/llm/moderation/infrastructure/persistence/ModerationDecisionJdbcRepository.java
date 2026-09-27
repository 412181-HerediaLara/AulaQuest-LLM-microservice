package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Adaptador de persistencia JDBC para auditoría inmutable e idempotencia de
 * decisiones de moderación. */
@Repository
public class ModerationDecisionJdbcRepository implements ModerationDecisionRepositoryPort {

  /** Acceso JDBC directo a la tabla de decisiones de moderación. */
  private final JdbcTemplate jdbcTemplate;

  /** Mapea una fila de {@code llm.moderation_decisions} a una decisión de
   * dominio. */
  private final RowMapper<ModerationDecision> rowMapper =
      (rs, rowNum) -> {
        String messageId = rs.getString("message_id");
        ModerationDecisionEnum decision = ModerationDecisionEnum.valueOf(rs.getString("decision"));
        String reasonCode = rs.getString("reason_code");
        String classifierUsed = rs.getString("classifier_used");
        long latencyMs = rs.getLong("latency_ms");
        String incidentStr = rs.getString("incident_id");
        UUID incidentId = incidentStr != null ? UUID.fromString(incidentStr) : null;
        String contentHash = rs.getString("content_hash");
        String degradationReason = null;
        try {
          degradationReason = rs.getString("degradation_reason");
        } catch (Exception ignored) {
          // Columna ausente en esquemas antiguos o proyecciones parciales
        }

        return new ModerationDecision(
            messageId,
            decision,
            new ModerationDecision.ClassifierRun(reasonCode, classifierUsed, latencyMs),
            incidentId,
            contentHash,
            degradationReason);
      };

  /** @param jdbcTemplateParam acceso JDBC directo a la tabla de decisiones */
  public ModerationDecisionJdbcRepository(JdbcTemplate jdbcTemplateParam) {
    this.jdbcTemplate = jdbcTemplateParam;
  }

  /** No pensado para extensión.
   * @param messageId identificador del mensaje evaluado
   * @return la decisión previa, si existe */
  @Override
  public Optional<ModerationDecision> findByMessageId(String messageId) {
    String sql =
        """
    SELECT message_id, decision, reason_code, classifier_used, latency_ms, incident_id, content_hash, degradation_reason
    FROM llm.moderation_decisions
    WHERE message_id = ?
""";
    try {
      ModerationDecision decision = jdbcTemplate.queryForObject(sql, rowMapper, messageId);
      return Optional.ofNullable(decision);
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  /** No pensado para extensión.
   * @param decision decisión de moderación a auditar
   * @param courseId id de curso/cohorte del mensaje evaluado
   * @param senderRole rol del emisor del mensaje
   * @param messageText texto del mensaje; solo se persiste si no es ALLOW */
  @Override
  public void save(
      ModerationDecision decision, String courseId, String senderRole, String messageText) {
    // Minimización de datos estricta: si la decisión es ALLOW, el texto del
    // mensaje NUNCA se persiste
    String textToPersist = decision.shouldPersistText() ? messageText : null;

    String sql =
        """
    INSERT INTO llm.moderation_decisions (
        message_id, course_id, sender_role, decision, reason_code,
        classifier_used, latency_ms, incident_id, content_hash, message_text, degradation_reason
    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    ON CONFLICT (message_id) DO NOTHING
""";

    jdbcTemplate.update(
        sql,
        decision.getMessageId(),
        courseId,
        senderRole,
        decision.getDecision().name(),
        decision.getReasonCode(),
        decision.getClassifierUsed(),
        decision.getLatencyMs(),
        decision.getIncidentId(),
        decision.getContentHash(),
        textToPersist,
        decision.getDegradationReason());
  }

  /** Purga (a {@code NULL}) el texto de las decisiones asociadas a los
   * incidentes dados. No pensado para extensión.
   * @param incidentIds ids de incidentes cuyas decisiones purgar
   * @param now momento a registrar como fecha de purga
   * @return cantidad de decisiones purgadas */
  public int purgeByIncidentIds(
      java.util.Collection<UUID> incidentIds, java.time.OffsetDateTime now) {
    if (incidentIds == null || incidentIds.isEmpty()) {
      return 0;
    }
    String placeholders = String.join(",", java.util.Collections.nCopies(incidentIds.size(), "?"));
    String sql =
        "UPDATE llm.moderation_decisions SET message_text = NULL, purged_at = ? WHERE incident_id"
            + " IN ("
            + placeholders
            + ")";
    java.util.List<Object> params = new java.util.ArrayList<>();
    params.add(now);
    params.addAll(incidentIds);
    return jdbcTemplate.update(sql, params.toArray());
  }

  /** Purga (a {@code NULL}) el texto de decisiones independientes o huérfanas
   * anteriores al cutoff. No pensado para extensión.
   * @param cutoff instante de corte: solo decisiones creadas en o antes
   * @param now momento a registrar como fecha de purga
   * @return cantidad de decisiones purgadas */
  public int purgeStandaloneBefore(java.time.OffsetDateTime cutoff, java.time.OffsetDateTime now) {
    String sql =
        """
            UPDATE llm.moderation_decisions
            SET message_text = NULL, purged_at = ?
            WHERE created_at <= ? AND message_text IS NOT NULL
        """;
    return jdbcTemplate.update(sql, now, cutoff);
  }
}
