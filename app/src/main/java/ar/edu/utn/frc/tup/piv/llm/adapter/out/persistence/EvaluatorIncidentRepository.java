package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Incidentes de evaluador caído (US #369). Una caída es un solo incidente
 * abierto, sin importar cuántos intentos difiera. */
@Repository
public class EvaluatorIncidentRepository {

  /** Clave del bloqueo consultivo que serializa la apertura de incidentes. */
  private static final long INCIDENT_LOCK_KEY = 4711L;

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource del servicio */
  public EvaluatorIncidentRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Abre un incidente solo si no hay otro abierto.
   * El bloqueo consultivo serializa dos diferimientos concurrentes; se libera
   * al terminar la transacción del que llama.
   * @param reasonCode código ciego del motivo, nunca el mensaje del proveedor
   * @param deploymentId despliegue del evaluador, si se conoce
   * @return el incidente recién creado, o vacío si ya había uno abierto */
  public Optional<EvaluatorIncident> openIncidentIfNone(String reasonCode, UUID deploymentId) {
    // La función devuelve void: pedirla como escalar falla, por eso queryForList.
    jdbc.queryForList("select pg_advisory_xact_lock(?)", INCIDENT_LOCK_KEY);
    if (findOpenIncident().isPresent()) {
      return Optional.empty();
    }
    UUID incidentId = UUID.randomUUID();
    Instant openedAt = Instant.now();
    jdbc.update(
        """
        insert into llm.evaluator_incidents (id, status, reason_code, deployment_id, opened_at)
        values (?, 'OPEN', ?, ?, ?)
        """,
        incidentId,
        reasonCode,
        deploymentId,
        Timestamp.from(openedAt));
    return Optional.of(new EvaluatorIncident(incidentId, "OPEN", reasonCode, deploymentId, openedAt));
  }

  /** @param incidentId incidente a resolver
   * @return {@code true} solo si esta llamada lo pasó de abierto a resuelto */
  public boolean resolveIncident(UUID incidentId) {
    return jdbc.update(
            """
            update llm.evaluator_incidents set status = 'RESOLVED', resolved_at = now()
            where id = ? and status = 'OPEN'
            """,
            incidentId)
        == 1;
  }

  /** @return el incidente abierto del evaluador, si existe */
  public Optional<EvaluatorIncident> findOpenIncident() {
    return jdbc
        .query(
            """
            select id, status, reason_code, deployment_id, opened_at
            from llm.evaluator_incidents
            where status = 'OPEN'
            """,
            (rs, row) -> mapIncident(rs))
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
