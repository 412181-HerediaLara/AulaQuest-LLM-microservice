package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationStateMachine;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Transiciones de estado de las corridas de calibración . */
@Service
public class CalibrationWorkflowService {
  /** Persistencia del estado de las corridas. */
  private final CalibrationWorkflowStore store;
  /** Activa el evaluador del curso con su calibración; falta en tests. */
  private final CourseEvaluatorCalibrationService courseEvaluators;
  /** Calibración pagada por el docente (fase 4c), o {@code null}. */
  private ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibration teacherKeys;

  /** @param storeParam persistencia del estado de corridas */
  public CalibrationWorkflowService(CalibrationWorkflowStore storeParam) {
    this(storeParam, null);
  }

  /** @param storeParam persistencia del estado de corridas
   * @param courseEvaluatorsParam evaluador de cada curso (diseño §9.3) */
  @org.springframework.beans.factory.annotation.Autowired
  public CalibrationWorkflowService(
      CalibrationWorkflowStore storeParam, CourseEvaluatorCalibrationService courseEvaluatorsParam) {
    this.store = storeParam;
    this.courseEvaluators = courseEvaluatorsParam;
  }

  /** @param teacherKeysParam calibración pagada por la key del docente */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setTeacherKeys(ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibration teacherKeysParam) {
    this.teacherKeys = teacherKeysParam;
  }

  /** Transiciona una corrida de QUEUED a RUNNING.
   * @param runId id de la corrida a iniciar
   * @throws IllegalStateException si la corrida no estaba en QUEUED */
  @Transactional
  public void start(UUID runId) {
    transition(
        runId,
        CalibrationStateMachine.CalibrationState.QUEUED,
        CalibrationStateMachine.CalibrationState.RUNNING);
  }

  /** Transiciona una corrida de RUNNING a PASSED o FAILED.
   * @param runId id de la corrida a cerrar
   * @param passed true si la calibración pasó los umbrales de PAR-14
   * @throws IllegalStateException si la corrida no estaba en RUNNING */
  @Transactional
  public void finish(UUID runId, boolean passed) {
    transition(
        runId,
        CalibrationStateMachine.CalibrationState.RUNNING,
        passed
            ? CalibrationStateMachine.CalibrationState.PASSED
            : CalibrationStateMachine.CalibrationState.FAILED);
  }

  /** Activa una corrida ya aprobada (PASSED) para el curso y, si calibró el
   * evaluador propio del curso, lo deja activo.
   * @param courseId id del curso/cohorte
   * @param runId id de la corrida a activar
   * @param actor docente/admin que activa la calibración
   * @throws IllegalStateException si la corrida no está en estado PASSED */
  @Transactional
  public void activate(UUID courseId, UUID runId, CallerIdentity actor) {
    if (!store.isPassed(courseId, runId)) {
      throw new CalibrationConflictException(
          "CALIBRATION_RUN_NOT_PASSED", "Only a passed calibration can be activated");
    }
    store.activate(courseId, runId, actor);
    // Pagada por el docente: su modelo no tiene calibración base de la
    // plataforma; queda como evaluador del curso y su key se activa acá mismo.
    if (teacherKeys != null && teacherKeys.promoteIfTeacherFunded(courseId, runId)) {
      return;
    }
    if (courseEvaluators != null) {
      courseEvaluators.activateCourseEvaluator(courseId, runId);
      courseEvaluators.pinCertifiedTeam(courseId, runId, actor.delegatedUserId());
    }
  }

  private void transition(
      UUID runId,
      CalibrationStateMachine.CalibrationState from,
      CalibrationStateMachine.CalibrationState to) {
    if (!store.transition(runId, from, to)) {
      throw new IllegalStateException("Calibration transition rejected");
    }
  }

  /** Puerto de persistencia del estado de las corridas. */
  public interface CalibrationWorkflowStore {
    /** @param runId id de la corrida
     * @param from estado esperado antes de la transición
     * @param to estado destino
     * @return true si se aplicó (la corrida estaba en {@code from}) */
    boolean transition(
        UUID runId,
        CalibrationStateMachine.CalibrationState from,
        CalibrationStateMachine.CalibrationState to);

    /** @param runId id de la corrida
     * @return true si la corrida está en estado PASSED */
    boolean isPassed(UUID runId);

    /** @param courseId id del curso/cohorte
     * @param runId id de la corrida
     * @return true si la corrida existe en ese curso y está en estado PASSED */
    boolean isPassed(UUID courseId, UUID runId);

    /** @param courseId id del curso/cohorte
     * @param runId id de la corrida a activar
     * @param actor docente/admin que activa la calibración */
    void activate(UUID courseId, UUID runId, CallerIdentity actor);
  }
}
