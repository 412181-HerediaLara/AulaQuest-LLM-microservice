package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Adaptador de persistencia JDBC para auditoría inmutable e idempotencia de
 * decisiones de moderación. Desde V60 es append-only: una clave puede tener un
 * {@code PENDING} y su decisión final, que lo reemplaza con {@code supersedes_id}
 * (H02-02). */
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
        } catch (java.sql.SQLException ignored) {
          // Columna ausente en esquemas antiguos o proyecciones parciales
        }

        String severity = null;
        try {
          severity = rs.getString("severity");
        } catch (java.sql.SQLException ignored) {
          // Columna ausente en esquemas antiguos o proyecciones parciales
        }

        String category = null;
        try {
          category = rs.getString("category");
        } catch (java.sql.SQLException ignored) {
          // Columna ausente en esquemas antiguos o proyecciones parciales
        }

        return new ModerationDecision(
            messageId,
            decision,
            new ModerationDecision.ClassifierRun(reasonCode, classifierUsed, latencyMs),
            incidentId,
            contentHash,
            degradationReason)
            .withSeverity(severity)
            .withCategory(category);
      };

  /** Vigente = la fila de la clave que ninguna otra reemplaza (append-only,
   * H-8e). No depende de created_at, que empata dentro de una misma
   * transacción. */
  private static final String LATEST_BY_KEY_SQL =
      """
      SELECT d.message_id, d.decision, d.reason_code, d.classifier_used, d.latency_ms, d.incident_id,
             d.content_hash, d.degradation_reason, d.severity, d.category
      FROM llm.moderation_decisions d
      WHERE d.message_id = ?
        AND NOT EXISTS (SELECT 1 FROM llm.moderation_decisions s WHERE s.supersedes_id = d.id)
      LIMIT 1
      """;

  /** Una decisión por su {@code decision_id} público, que se guarda en
   * {@code incident_id} (contrato 1.2.0). */
  private static final String BY_DECISION_ID_SQL =
      """
      SELECT d.message_id, d.decision, d.reason_code, d.classifier_used, d.latency_ms, d.incident_id,
             d.content_hash, d.degradation_reason, d.severity, d.category
      FROM llm.moderation_decisions d
      WHERE d.incident_id = ?
      LIMIT 1
      """;

  /** Columnas que devuelven los INSERT ... RETURNING de EP-08. */
  private static final String RETURNING_COLUMNS =
      " RETURNING message_id, decision, reason_code, classifier_used, latency_ms, incident_id,"
          + " content_hash, degradation_reason, severity, category";

  /** @param jdbcTemplateParam acceso JDBC directo a la tabla de decisiones */
  public ModerationDecisionJdbcRepository(JdbcTemplate jdbcTemplateParam) {
    this.jdbcTemplate = jdbcTemplateParam;
  }

  /** Desde V60 una clave puede tener un PENDING y su decisión final: devuelve la
   * vigente. No pensado para extensión.
   * @param messageId identificador del mensaje evaluado
   * @return la decisión vigente, si existe */
  @Override
  public Optional<ModerationDecision> findByMessageId(String messageId) {
    return findLatestByKey(messageId);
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
    ON CONFLICT (message_id, supersedes_id) DO NOTHING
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

  /** E-7: nunca guarda texto; ON CONFLICT (V60) evita duplicar la clave.
   * @param decision decisión a insertar
   * @param courseId id de curso/cohorte del mensaje evaluado
   * @param senderRole rol del emisor del mensaje
   * @param messageText ignorado: nunca se persiste (E-7)
   * @return la insertada, o la vigente si la clave ya estaba decidida */
  @Override
  public ModerationDecision insertIfAbsent(
      ModerationDecision decision, String courseId, String senderRole, String messageText) {
    String sql =
        """
        INSERT INTO llm.moderation_decisions (
            message_id, course_id, sender_role, decision, reason_code, classifier_used, latency_ms,
            incident_id, content_hash, message_text, degradation_reason, severity, category,
            supersedes_id
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, NULL)
        ON CONFLICT (message_id, supersedes_id) DO NOTHING
        """
            + RETURNING_COLUMNS;

    List<ModerationDecision> inserted =
        jdbcTemplate.query(
            sql,
            rowMapper,
            decision.getMessageId(),
            courseId,
            senderRole,
            decision.getDecision().name(),
            decision.getReasonCode(),
            decision.getClassifierUsed(),
            decision.getLatencyMs(),
            decision.getIncidentId(),
            decision.getContentHash(),
            decision.getDegradationReason(),
            decision.getSeverity(),
            decision.getCategory());

    if (!inserted.isEmpty()) {
      return inserted.get(0);
    }
    // Ya existía: devuelvo la vigente sin crear fila nueva (idempotencia).
    return findLatestByKey(decision.getMessageId()).orElse(decision);
  }

  /** Social decisions retain the original sender for safe replay.
   * @param decision decision
   * @param courseId cohort
   * @param senderId sender
   * @return inserted or winning decision */
  @Override
  public ModerationDecision insertCandidate(
      ModerationDecision decision, String courseId, String senderId) {
    String sql =
        """
        INSERT INTO llm.moderation_decisions (
            message_id, course_id, sender_id, decision, reason_code, classifier_used, latency_ms,
            incident_id, content_hash, message_text, degradation_reason, severity, category,
            supersedes_id
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, NULL)
        ON CONFLICT (message_id, supersedes_id) DO NOTHING
        """
            + RETURNING_COLUMNS;

    List<ModerationDecision> inserted =
        jdbcTemplate.query(
            sql,
            rowMapper,
            decision.getMessageId(),
            courseId,
            senderId,
            decision.getDecision().name(),
            decision.getReasonCode(),
            decision.getClassifierUsed(),
            decision.getLatencyMs(),
            decision.getIncidentId(),
            decision.getContentHash(),
            decision.getDegradationReason(),
            decision.getSeverity(),
            decision.getCategory());

    if (!inserted.isEmpty()) {
      return inserted.get(0);
    }
    // Ya existía: devuelvo la vigente sin crear fila nueva (idempotencia).
    return findLatestByKey(decision.getMessageId()).orElse(decision);
  }

  /** No content is read to validate a known origin.
   * @param messageId key
   * @param courseId cohort
   * @param senderId sender
   * @return whether a known origin conflicts */
  @Override
  public boolean originConflicts(String messageId, String courseId, String senderId) {
    return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
        SELECT EXISTS (SELECT 1 FROM llm.moderation_decisions
          WHERE message_id = ? AND (
            (course_id IS NOT NULL AND course_id IS DISTINCT FROM ?)
            OR (sender_id IS NOT NULL AND sender_id IS DISTINCT FROM ?)))
        """, Boolean.class, messageId, courseId, senderId));
  }


  /** @param messageId clave del PENDING que se reemplaza (si ya no lo es, choca
   *     con la primera fila y se devuelve la vigente)
   * @param decision decisión final
   * @param courseId id de curso/cohorte
   * @param senderRole rol del emisor; messageText se ignora (E-7)
   * @return la decisión final, o la vigente si ya existía */
  @Override
  public ModerationDecision insertSuperseding(
      String messageId,
      ModerationDecision decision,
      String courseId,
      String senderRole,
      String messageText) {
    String sql =
        """
        INSERT INTO llm.moderation_decisions (
            message_id, course_id, sender_role, decision, reason_code, classifier_used, latency_ms,
            incident_id, content_hash, message_text, degradation_reason, severity, category,
            supersedes_id
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, (SELECT d.id FROM llm.moderation_decisions d
                 WHERE d.message_id = ? AND d.decision = 'PENDING'
                   AND NOT EXISTS (SELECT 1 FROM llm.moderation_decisions s WHERE s.supersedes_id = d.id)))
        ON CONFLICT (message_id, supersedes_id) DO NOTHING
        """
            + RETURNING_COLUMNS;

    List<ModerationDecision> inserted =
        jdbcTemplate.query(
            sql,
            rowMapper,
            decision.getMessageId(),
            courseId,
            senderRole,
            decision.getDecision().name(),
            decision.getReasonCode(),
            decision.getClassifierUsed(),
            decision.getLatencyMs(),
            decision.getIncidentId(),
            decision.getContentHash(),
            decision.getDegradationReason(),
            decision.getSeverity(),
            decision.getCategory(),
            messageId);

    if (!inserted.isEmpty()) {
      return inserted.get(0);
    }
    return findLatestByKey(messageId).orElse(decision);
  }

  /** No pensado para extensión.
   * @param decision decisión nueva
   * @param courseId id de curso/cohorte del mensaje evaluado
   * @param senderRole rol del emisor del mensaje
   * @param messageText ignorado: nunca se persiste (E-7)
   * @return la decisión nueva, o la vigente si otra ya la reemplazó */
  @Override
  public ModerationDecision replaceLatest(
      ModerationDecision decision, String courseId, String senderRole, String messageText) {
    String sql =
        """
        INSERT INTO llm.moderation_decisions (
            message_id, course_id, sender_role, decision, reason_code, classifier_used, latency_ms,
            incident_id, content_hash, message_text, degradation_reason, severity, category,
            supersedes_id
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, (SELECT d.id FROM llm.moderation_decisions d
                 WHERE d.message_id = ?
                   AND NOT EXISTS (SELECT 1 FROM llm.moderation_decisions s WHERE s.supersedes_id = d.id)))
        ON CONFLICT (message_id, supersedes_id) DO NOTHING
        """
            + RETURNING_COLUMNS;

    List<ModerationDecision> inserted =
        jdbcTemplate.query(
            sql,
            rowMapper,
            decision.getMessageId(),
            courseId,
            senderRole,
            decision.getDecision().name(),
            decision.getReasonCode(),
            decision.getClassifierUsed(),
            decision.getLatencyMs(),
            decision.getIncidentId(),
            decision.getContentHash(),
            decision.getDegradationReason(),
            decision.getSeverity(),
            decision.getCategory(),
            decision.getMessageId());

    if (!inserted.isEmpty()) {
      return inserted.get(0);
    }
    return findLatestByKey(decision.getMessageId()).orElse(decision);
  }

  /** No pensado para extensión.
   * @param idempotencyKey clave de idempotencia
   * @return la decisión vigente de la clave, si existe */
  @Override
  public Optional<ModerationDecision> findLatestByKey(String idempotencyKey) {
    try {
      return Optional.ofNullable(
          jdbcTemplate.queryForObject(LATEST_BY_KEY_SQL, rowMapper, idempotencyKey));
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  /** No pensado para extensión.
   * @param messageId clave de idempotencia del mensaje
   * @return el curso/cohorte de la decisión vigente, si tiene */
  @Override
  public Optional<String> findCourseIdByKey(String messageId) {
    return jdbcTemplate
        .query(
            "select course_id from llm.moderation_decisions where message_id = ?"
                + " order by created_at desc limit 1",
            (rs, row) -> rs.getString("course_id"),
            messageId)
        .stream()
        .filter(Objects::nonNull)
        .findFirst();
  }

  /** No pensado para extensión.
   * @param decisionId id público de la decisión
   * @return la decisión, si existe */
  @Override
  public Optional<ModerationDecision> findByDecisionId(UUID decisionId) {
    try {
      return Optional.ofNullable(
          jdbcTemplate.queryForObject(BY_DECISION_ID_SQL, rowMapper, decisionId));
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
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
    List<Object> params = new java.util.ArrayList<>();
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
