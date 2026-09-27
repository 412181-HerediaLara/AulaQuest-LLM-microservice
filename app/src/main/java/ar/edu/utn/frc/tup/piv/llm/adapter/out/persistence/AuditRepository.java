package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de eventos de auditoría de acciones administrativas. */
@Repository
public class AuditRepository {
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
}
