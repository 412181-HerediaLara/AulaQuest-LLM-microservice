package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.eventId;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationActivationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort.Correlation;
import java.time.OffsetDateTime;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationStateMachine.CalibrationState;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia de la cola de trabajo de evaluación diferida de una
 * calibración. */
@Repository
public class JdbcCalibrationWorkflowStore
    implements CalibrationWorkflowService.CalibrationWorkflowStore {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Registra los eventos de auditoría del flujo de calibración. */
  private final AuditRepository audit;
  /** Durable activation event publisher. */
  private final CalibrationActivationEventPort events;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param auditParam repositorio de auditoría
   * @param eventsParam publisher for durable activation events. */
  @org.springframework.beans.factory.annotation.Autowired
  public JdbcCalibrationWorkflowStore(JdbcTemplate jdbcParam, AuditRepository auditParam,
      CalibrationActivationEventPort eventsParam) {
    this.jdbc = jdbcParam;
    this.audit = auditParam;
    this.events = eventsParam;
  }

  /** Constructor for focused persistence tests without an outbox adapter.
   * @param jdbcParam database access
   * @param auditParam audit persistence */
  public JdbcCalibrationWorkflowStore(JdbcTemplate jdbcParam, AuditRepository auditParam) {
    this(jdbcParam, auditParam, null);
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

  /** Verifica si una corrida de calibración del curso pasó.
   * @param course curso propietario de la corrida.
   * @param id corrida a verificar.
   * @return {@code true} si la corrida del curso está en estado PASSED. */
  @Override
  public boolean isPassed(UUID course, UUID id) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "select exists(select 1 from llm.calibration_runs r where r.id=?"
                + " and r.course_id=? and r.state='PASSED')",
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
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, course.toString());
    int activated =
        jdbc.update(
            "insert into llm.active_calibrations(course_id,calibration_run_id,"
                + " activated_by_user_id,activated_at,activation_id,deployment_provider,deployment_model,"
                + " deployment_model_version,deployment_provider_fingerprint)"
                + " select ?,r.id,?,clock_timestamp(),gen_random_uuid(),d.provider_key,d.model_id,d.model_version,"
                + " r.provider_fingerprint from llm.calibration_runs r"
                + " join llm.model_deployments d on d.id=r.model_deployment_id"
                + " where r.id=? and r.course_id=?"
                + " on conflict(course_id) do update set calibration_run_id=excluded.calibration_run_id,"
                + " activated_by_user_id=excluded.activated_by_user_id,"
                + " deployment_provider=excluded.deployment_provider,"
                + " deployment_model=excluded.deployment_model,"
                + " deployment_model_version=excluded.deployment_model_version,"
                + " deployment_provider_fingerprint=excluded.deployment_provider_fingerprint,"
                + " activated_at=clock_timestamp(),activation_id=gen_random_uuid()"
                + " where llm.active_calibrations.activated_at"
                + " < transaction_timestamp()",
            course,
            actor.delegatedUserId(),
            run,
            course);
    if (activated == 0) {
      throw new CalibrationActivationConflictException();
    }
    if (events != null) {
      UUID activationId = jdbc.queryForObject(
          "select activation_id from llm.active_calibrations where course_id=?", UUID.class, course);
      String stage = jdbc.queryForObject(
          "select stage from llm.calibration_runs where id=?", String.class, run);
      events.activated(
          new Activation(eventId(activationId, "CALIBRATION_ACTIVATED"), activationId,
              course, stage, run, null, OffsetDateTime.now()),
          new Correlation(actor.requestId(), actor.traceparent()));
    }
    audit.record(
        "calibration.activated",
        "calibration-run",
        run,
        actor,
        "{\"courseId\":\"" + course + "\"}");
  }
}
