package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationStateMachine.CalibrationState;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de la cola de trabajo de evaluación diferida de una calibración. */
@Repository
public class JdbcCalibrationWorkflowStore
    implements CalibrationWorkflowService.CalibrationWorkflowStore {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Registra los eventos de auditoría del flujo de calibración. */
  private final AuditRepository audit;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param auditParam repositorio de auditoría. */
  public JdbcCalibrationWorkflowStore(JdbcTemplate jdbcParam, AuditRepository auditParam) {
    this.jdbc = jdbcParam;
    this.audit = auditParam;
  }

  /** Transiciona el estado de una corrida de calibración, de forma atómica y
   * condicionada al estado actual.
   * @param id corrida a transicionar.
   * @param from estado esperado actual.
   * @param to estado destino.
   * @return {@code true} si la transición se aplicó (el estado actual era */
  @Override
  public boolean transition(UUID id, CalibrationState from, CalibrationState to) {
    return jdbc.update(
            "update llm.calibration_runs set state=cast(? as llm.calibration_state),"
                + " started_at=case when ?='RUNNING' then now() else started_at end,"
                + " finished_at=case when ? in ('PASSED','FAILED','CANCELLED') then now() else"
                + " finished_at end where id=? and state=cast(? as llm.calibration_state)",
            to.name(),
            to.name(),
            to.name(),
            id,
            from.name())
        == 1;
  }

  /** Verifica si una corrida de calibración pasó.
   * @param id corrida a verificar.
   * @return {@code true} si la corrida está en estado PASSED. */
  @Override
  public boolean isPassed(UUID id) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "select exists(select 1 from llm.calibration_runs where id=? and state='PASSED')",
            Boolean.class,
            id));
  }

  /** Verifica si una corrida de calibración del curso pasó, incluyendo la
   * validación de su grupo de estabilidad si pertenece a uno.
   * @param course curso propietario de la corrida.
   * @param id corrida a verificar.
   * @return {@code true} si la corrida pasó y, de pertenecer a un grupo */
  @Override
  public boolean isPassed(UUID course, UUID id) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "select exists(select 1 from llm.calibration_runs r left join"
                + " llm.calibration_stability_groups g on g.id=r.stability_group_id where r.id=?"
                + " and r.course_id=? and r.state='PASSED' and (r.stability_group_id is null or"
                + " g.state='STABLE_PASSED'))",
            Boolean.class,
            id,
            course));
  }

  /** Activa una corrida como la calibración vigente del curso y registra el
   * evento de auditoría.
   * @param course curso al que se activa la calibración.
   * @param run corrida a activar.
   * @param actor identidad de quien activa la calibración. */
  @Override
  public void activate(UUID course, UUID run, CallerIdentity actor) {
    jdbc.update(
        "insert into llm.active_calibrations(course_id,calibration_run_id,activated_by_user_id)"
            + " values(?,?,?) on conflict(course_id) do update set"
            + " calibration_run_id=excluded.calibration_run_id,activated_by_user_id=excluded.activated_by_user_id,activated_at=now()",
        course,
        run,
        actor.delegatedUserId());
    audit.record(
        "calibration.activated",
        "calibration-run",
        run,
        actor,
        "{\"courseId\":\"" + course + "\"}");
  }

  /** Verifica si un desafío tiene una calibración vigente y aprobada asignada.
   * @param challenge desafío a verificar.
   * @return {@code true} si el desafío tiene calibración vigente y aprobada. */
  @Override
  public boolean hasValidCalibration(UUID challenge) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "select exists(select 1 from llm.challenge_calibration_assignments a join"
                + " llm.active_calibrations c on c.course_id=a.course_id and"
                + " c.calibration_run_id=a.calibration_run_id join llm.calibration_runs r on"
                + " r.id=c.calibration_run_id where a.challenge_id=? and r.state='PASSED')",
            Boolean.class,
            challenge));
  }

  /** Encola el intento contra la calibración asignada a su desafío.
   * @param attempt intento a evaluar.
   * @param challenge desafío del intento.
   * @param key clave de idempotencia para evitar encolados duplicados.
   * @return true si quedó en cola (nuevo o ya encolado); false si el desafío
   *     no tiene calibración asignada. */
  @Override
  public boolean enqueue(UUID attempt, UUID challenge, UUID key) {
    int inserted =
        jdbc.update(
            "insert into"
                + " llm.pending_evaluations(attempt_id,assignment_challenge_id,calibration_run_id,idempotency_key)"
                + " select ?,a.challenge_id,a.calibration_run_id,? from"
                + " llm.challenge_calibration_assignments a where a.challenge_id=? on"
                + " conflict(attempt_id) do nothing",
            attempt,
            key,
            challenge);
    return inserted > 0
        || Boolean.TRUE.equals(
            jdbc.queryForObject(
                "select exists(select 1 from llm.pending_evaluations where attempt_id=?)",
                Boolean.class,
                attempt));
  }

  /** Reclama la próxima evaluación en cola, con {@code SELECT ... FOR UPDATE
   * SKIP LOCKED} para repartir el trabajo entre workers concurrentes sin
   * bloquearse entre ellos.
   * @return la evaluación reclamada, si había alguna en cola. */
  @Override
  public Optional<CalibrationWorkflowService.QueuedEvaluation> claimNextQueued() {
    var rows =
        jdbc.query(
            "select p.id,p.assignment_challenge_id,p.calibration_run_id from"
                + " llm.pending_evaluations p where p.state='QUEUED' order by p.queued_at for"
                + " update skip locked limit 1",
            (rs, n) ->
                new CalibrationWorkflowService.QueuedEvaluation(
                    UUID.fromString(rs.getString("id")),
                    UUID.fromString(rs.getString("assignment_challenge_id")),
                    UUID.fromString(rs.getString("calibration_run_id"))));
    return rows.stream().findFirst();
  }

  /** Marca una evaluación en cola como en ejecución.
   * @param id evaluación a marcar.
   * @return {@code true} si se marcó (estaba en cola). */
  @Override
  public boolean markRunning(UUID id) {
    return jdbc.update(
            "update llm.pending_evaluations set state='RUNNING',started_at=now() where id=? and"
                + " state='QUEUED'",
            id)
        == 1;
  }
}
