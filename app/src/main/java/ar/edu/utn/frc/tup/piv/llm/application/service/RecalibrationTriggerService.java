package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Encola recalibraciones automáticas cuando corresponde. */
@Service
public class RecalibrationTriggerService implements RecalibrationScheduler.RecalibrationTrigger {
  /** Acceso JDBC para insertar las corridas de recalibración a encolar. */
  private final JdbcTemplate jdbc;

  /** @param j acceso JDBC para encolar recalibraciones */
  public RecalibrationTriggerService(JdbcTemplate j) {
    jdbc = j;
  }

  /** Encola una recalibración mensual para cada curso cuya calibración activa
   * venció el mes. */
  @Override
  @Transactional
  public void enqueueMonthlyDue() {
    jdbc.update(
        "insert into"
            + " llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
            + "model_deployment_id,reason,created_by_user_id,idempotency_key)"
            + " select"
            + " gen_random_uuid(),r.course_id,r.rubric_version_id,r.golden_set_version_id,"
            + "r.model_deployment_id,'MONTHLY',r.created_by_user_id,gen_random_uuid()"
            + " from llm.active_calibrations a join llm.calibration_runs r on"
            + " r.id=a.calibration_run_id where a.activated_at < now()-interval '1 month' and not"
            + " exists(select 1 from llm.calibration_runs q where q.course_id=r.course_id and"
            + " q.reason='MONTHLY' and q.state in ('QUEUED','RUNNING'))");
  }

  /** {@inheritDoc} Copia la rúbrica y el golden set de la calibración activa del
   * curso. */
  @Override
  @Transactional
  public void enqueueForCourseModelChange(UUID courseId, UUID deployment) {
    jdbc.update(
        "insert into"
            + " llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
            + "model_deployment_id,reason,created_by_user_id,idempotency_key)"
            + " select"
            + " gen_random_uuid(),r.course_id,r.rubric_version_id,r.golden_set_version_id,"
            + "?,'MODEL_CHANGED',r.created_by_user_id,gen_random_uuid()"
            + " from llm.active_calibrations a join llm.calibration_runs r on"
            + " r.id=a.calibration_run_id where a.course_id=? and not exists(select 1 from llm.calibration_runs q"
            + " where q.course_id=r.course_id and q.model_deployment_id=? and"
            + " q.reason='MODEL_CHANGED' and q.state in ('QUEUED','RUNNING'))",
        deployment, courseId, deployment);
  }

  /** @param deployment deployment cuyo cambio dispara la recalibración */
  @Override
  @Transactional
  public void enqueueForModelChange(UUID deployment) {
    jdbc.update(
        "insert into"
            + " llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
            + "model_deployment_id,reason,created_by_user_id,idempotency_key)"
            + " select"
            + " gen_random_uuid(),r.course_id,r.rubric_version_id,r.golden_set_version_id,"
            + "?,'MODEL_CHANGED',r.created_by_user_id,gen_random_uuid()"
            + " from llm.active_calibrations a join llm.calibration_runs r on"
            + " r.id=a.calibration_run_id"
            // Solo los cursos de la organización dueña del modelo: la de otra no usa esa key.
            + " where r.organization_id is not distinct from (select c.organization_id from llm.model_deployments d"
            + " join llm.provider_credentials c on c.id=d.credential_id where d.id=?)"
            + " and not exists(select 1 from llm.calibration_runs q"
            + " where q.course_id=r.course_id and q.model_deployment_id=? and"
            + " q.reason='MODEL_CHANGED' and q.state in ('QUEUED','RUNNING'))",
        deployment,
        deployment,
        deployment);
  }
}
