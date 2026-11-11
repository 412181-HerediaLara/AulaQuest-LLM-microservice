package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Incidentes de evaluador caído (US #369). Una caída es un solo incidente
 * abierto por organización, sin importar cuántos intentos difiera: la caída
 * del evaluador de una no frena la evaluación de otra. */
@Repository
public class EvaluatorIncidentRepository {

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /** Organización de la llamada. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource del servicio
   * @param organizationsParam organización de la llamada */
  public EvaluatorIncidentRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** Abre un incidente solo si no hay otro abierto: el índice único parcial lo
   * garantiza y {@code ON CONFLICT DO NOTHING} descarta al concurrente.
   * @param reasonCode código ciego del motivo, nunca el mensaje del proveedor
   * @param deploymentId despliegue del evaluador; hoy siempre {@code null}
   * @return el incidente recién creado, o vacío si ya había uno abierto */
  public Optional<EvaluatorIncident> openIncidentIfNone(String reasonCode, UUID deploymentId) {
    UUID incidentId = UUID.randomUUID();
    Instant openedAt = Instant.now();
    int inserted =
        jdbc.update(
            """
            insert into llm.evaluator_incidents (id, organization_id, status, reason_code, deployment_id, opened_at)
            values (?, ?, 'OPEN', ?, ?, ?)
            on conflict do nothing
            """,
            incidentId,
            organizations.organizationForWrite(),
            reasonCode,
            deploymentId,
            Timestamp.from(openedAt));
    return inserted == 1
        ? Optional.of(new EvaluatorIncident(incidentId, "OPEN", reasonCode, deploymentId, openedAt))
        : Optional.empty();
  }

  /** @param incidentId incidente a resolver
   * @return {@code true} solo si esta llamada lo pasó de abierto a resuelto */
  public boolean resolveIncident(UUID incidentId) {
    return jdbc.update(
            """
            update llm.evaluator_incidents set status = 'RESOLVED', resolved_at = now()
            where id = ? and status = 'OPEN' and organization_id = ?
            """,
            incidentId, organizations.organizationFilter())
        == 1;
  }

  /** @return el incidente abierto del evaluador, si existe */
  public Optional<EvaluatorIncident> findOpenIncident() {
    return jdbc
        .query(
            """
            select id, status, reason_code, deployment_id, opened_at
            from llm.evaluator_incidents
            where status = 'OPEN' and organization_id = ?
            """,
            (rs, row) -> mapIncident(rs),
            organizations.organizationFilter())
        .stream()
        .findFirst();
  }

  /** @param incidentId incidente a buscar
   * @return el incidente, abierto o resuelto */
  public Optional<EvaluatorIncident> findById(UUID incidentId) {
    return jdbc
        .query(
            """
            select id, status, reason_code, deployment_id, opened_at
            from llm.evaluator_incidents
            where id = ?
            """,
            (rs, row) -> mapIncident(rs),
            incidentId)
        .stream()
        .findFirst();
  }

  private static EvaluatorIncident mapIncident(ResultSet rs) throws SQLException {
    return new EvaluatorIncident(
        rs.getObject("id", UUID.class),
        rs.getString("status"),
        rs.getString("reason_code"),
        rs.getObject("deployment_id", UUID.class),
        rs.getTimestamp("opened_at").toInstant());
  }

  /** @param id identificador del incidente
   * @param status OPEN o RESOLVED
   * @param reasonCode código ciego del motivo
   * @param deploymentId despliegue del evaluador, si se conoce
   * @param openedAt momento de apertura */
  public record EvaluatorIncident(
      UUID id, String status, String reasonCode, UUID deploymentId, Instant openedAt) { }
}
