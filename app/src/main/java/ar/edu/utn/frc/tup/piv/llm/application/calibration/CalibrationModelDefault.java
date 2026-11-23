package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import java.util.Optional;
import java.util.UUID;

/** Modelo con el que se calibra cuando no se elige uno: el objetivo elegido
 * por administración; si no existe, el evaluador del curso o el vigente. */
public final class CalibrationModelDefault {

  private CalibrationModelDefault() { }

  /** @param runs modelos de calibración
   * @param courseId curso; null para la plataforma
   * @return el modelo por defecto, si hay alguno */
  public static Optional<DeploymentTarget> of(CalibrationDraftRunPort runs, UUID courseId) {
    if (courseId == null) {
      return runs.calibrationTarget().or(() -> runs.activeEvaluator(null));
    }
    return runs.calibrationTarget().or(() -> runs.courseEvaluator(courseId))
        .or(() -> runs.activeEvaluator(courseId));
  }
}
