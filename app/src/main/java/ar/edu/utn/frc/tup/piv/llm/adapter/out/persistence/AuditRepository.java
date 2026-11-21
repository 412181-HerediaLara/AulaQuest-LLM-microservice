package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderFundsAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricPackAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricPublicationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ShadowRunAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorInteractionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatAuditPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de eventos de auditoría de acciones administrativas. */
@Repository
public class AuditRepository
    implements CalibrationAuditPort, RubricPackAuditPort, AuditLoggingPort, ProviderFundsAuditPort,
        AuditRecordPort, RubricPublicationAuditPort, UserConsumptionAuditPort, ShadowRunAuditPort,
        TutorInteractionAuditPort, RagChatAuditPort, ProviderAdminAuditPort {
  /** Tipo de recurso de las operaciones sobre credenciales de proveedor. */
  private static final String PROVIDER_CREDENTIAL = "provider-credential";
  /** Initial capacity for scoped SQL predicate construction. */
  private static final int INITIAL_WHERE_BUFFER_CAPACITY = 64;

  /** Mapper for safe audit metadata stored as JSONB. */
  private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public AuditRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Registra un evento de auditoría con su actor y contexto de trazabilidad.
   * @param action acción realizada.
   * @param type tipo del recurso afectado.
   * @param resourceId id del recurso afectado.
   * @param actor identidad del actor que realizó la acción.
   * @param details detalle adicional del evento, en JSON. */
  @Override
  public void record(
      String action, String type, UUID resourceId, CallerIdentity actor, String details) {
    jdbc.update(
        "insert into llm.audit_events (action, actor_service, actor_user_id, resource_type,"
            + " resource_id, request_id, traceparent, details) values (?, ?, ?, ?, ?, ?, ?,"
            + " ?::jsonb)",
        action,
        actor.serviceId(),
        actor.delegatedUserId(),
        type,
        resourceId,
        actor.requestId(),
        actor.traceparent(),
        details);
  }

  /** {@inheritDoc} */
  @Override
  public void record(String event, UUID resourceId, UUID courseId, CallerIdentity actor) {
    record(event, "rubric-version", resourceId, actor, "{\"courseId\":\"" + courseId + "\"}");
  }

  /** Appends safe calibration event metadata. */
  @Override
  public void append(CalibrationAuditPort.AuditEvent event) {
    CalibrationAuditPort.AuditMetadata metadata = event.metadata();
    CalibrationAuditPort.AuditScope scope = metadata.scope();
    CalibrationAuditPort.AuditActor actor = metadata.actor();
    CalibrationAuditPort.AuditAction action = metadata.action();
    CalibrationAuditPort.AuditCorrelation correlation = metadata.correlation();
    CalibrationAuditPort.AuditEvidence evidence = metadata.evidence();
    CalibrationAuditPort.AuditIntegrity integrity = evidence.integrity();
    jdbc.update(
        "insert into llm.audit_events (id, action, actor_service, actor_user_id, resource_type,"
            + " resource_id, request_id, traceparent, details, course_id, challenge_id,"
            + " calibration_run_id, actor_role, reason_code, event_version, payload_sha256, occurred_at)"
            + " values (?, ?, 'llm-service', ?, 'CALIBRATION', ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?)",
        event.eventId(), action.action(), actor.actorId(),
        scope.calibrationRunId() != null ? scope.calibrationRunId()
            : scope.challengeId() != null ? scope.challengeId() : scope.courseId(),
        correlation.requestId(), correlation.traceparent(), json(evidence.safeDetails()), scope.courseId(),
        scope.challengeId(), scope.calibrationRunId(), actor.actorRole(), action.reasonCode(),
        integrity.eventVersion(), integrity.payloadSha256(),
        evidence.occurredAt() == null ? null : Timestamp.from(evidence.occurredAt()));
  }

  // A diferencia de record, fija el id, la fecha del hecho y la organización de
  // la credencial: el evento que se publica sale de esta misma fila.
  /** {@inheritDoc} */
  @Override
  public void append(ProviderAdminFact fact) {
    CallerIdentity actor = fact.actor();
    jdbc.update(
        "insert into llm.audit_events (id, action, actor_service, actor_user_id, resource_type,"
            + " resource_id, request_id, traceparent, details, occurred_at, course_id, organization_id)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)",
        fact.id(), fact.action().auditAction(), actor.serviceId(), actor.delegatedUserId(), PROVIDER_CREDENTIAL,
        fact.credential().id(), actor.requestId(), actor.traceparent(), json(fact.auditDetails()),
        Timestamp.from(fact.occurredAt()), fact.credential().courseCohortId(),
        fact.credential().organizationId());
  }

  /** Reads one course-scoped page with optional time and action filters. */
  @Override
  public CalibrationAuditPort.AuditPage findByCourse(
      UUID courseId, CalibrationAuditPort.AuditQuery query) {
    return find("resource_type = 'CALIBRATION' and course_id = ?", query, courseId);
  }

  private String json(Map<String, ?> safeDetails) {
    try {
      return JSON_MAPPER.writeValueAsString(safeDetails);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException("Audit details could not be encoded", exception);
    }
  }

  private Map<String, String> parseJson(String details) {
    try {
      return JSON_MAPPER.readValue(details, new TypeReference<>() { });
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Stored audit details are invalid", exception);
    }
  }

  private CalibrationAuditPort.AuditPage find(
      String scopePredicate, CalibrationAuditPort.AuditQuery query, Object... scopeParameters) {
    StringBuilder where = new StringBuilder(INITIAL_WHERE_BUFFER_CAPACITY)
        .append(" where ").append(scopePredicate);
    var parameters = new java.util.ArrayList<Object>(List.of(scopeParameters));
    if (query.from() != null) {
      where.append(" and occurred_at >= ?");
      parameters.add(Timestamp.from(query.from()));
    }
    if (query.to() != null) {
      where.append(" and occurred_at < ?");
      parameters.add(Timestamp.from(query.to()));
    }
    if (query.action() != null && !query.action().isBlank()) {
      where.append(" and action = ?");
      parameters.add(query.action());
    }
    Long total = jdbc.queryForObject(
        "select count(*) from llm.audit_events" + where, Long.class, parameters.toArray());
    parameters.add(query.size());
    parameters.add((long) query.page() * query.size());
    List<CalibrationAuditPort.AuditEvent> events = jdbc.query(
        "select id, course_id, challenge_id, calibration_run_id, actor_user_id, actor_role, details::text as details,"
            + " action, reason_code, request_id, traceparent, event_version, payload_sha256, occurred_at"
            + " from llm.audit_events" + where
            + " order by occurred_at desc, id limit ? offset ?",
        (rs, row) -> event(rs),
        parameters.toArray());
    return new CalibrationAuditPort.AuditPage(
        events, query.page(), query.size(), total == null ? 0 : total);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<CalibrationAuditPort.AuditEvent> lastEvaluatorPromotion(UUID runId) {
    return jdbc.query(
        "select id, course_id, challenge_id, calibration_run_id, actor_user_id, actor_role, details::text as details,"
            + " action, reason_code, request_id, traceparent, event_version, payload_sha256, occurred_at"
            + " from llm.audit_events where calibration_run_id = ?"
            + " and action in ('EVALUATOR_PROMOTED', 'EVALUATOR_ACTIVATED',"
            + " 'EVALUATOR_PROMOTION_FAILED')"
            + " order by occurred_at desc, id limit 1",
        (rs, row) -> event(rs), runId).stream().findFirst();
  }

  private CalibrationAuditPort.AuditEvent event(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new CalibrationAuditPort.AuditEvent(
            rs.getObject("id", UUID.class),
            new CalibrationAuditPort.AuditMetadata(
                new CalibrationAuditPort.AuditScope(
                    rs.getObject("course_id", UUID.class), rs.getObject("challenge_id", UUID.class),
                    rs.getObject("calibration_run_id", UUID.class)),
                new CalibrationAuditPort.AuditActor(
                    rs.getObject("actor_user_id", UUID.class), rs.getString("actor_role")),
                new CalibrationAuditPort.AuditAction(rs.getString("action"), rs.getString("reason_code")),
                new CalibrationAuditPort.AuditCorrelation(
                    rs.getString("request_id"), rs.getString("traceparent")),
                new CalibrationAuditPort.AuditEvidence(
                    new CalibrationAuditPort.AuditIntegrity(
                        rs.getInt("event_version"), rs.getString("payload_sha256")),
                    parseJson(rs.getString("details")),
                    rs.getTimestamp("occurred_at").toInstant())));
  }
}
