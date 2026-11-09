package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import java.util.Optional;
import java.util.UUID;

/** Modelo con el que se calibra cuando no se elige uno: lo que muestra la
 * pestaña "Modelos LLM". Un curso usa el suyo o, si no tiene, el evaluador
 * en uso; la plataforma, el candidato o, si no hay, el evaluador en uso. */
public final class CalibrationModelDefault {

  private CalibrationModelDefault() { }

  /** @param runs modelos de calibración
   * @param courseId curso; null para la plataforma
   * @return el modelo por defecto, si hay alguno */
  public static Optional<DeploymentTarget> of(CalibrationDraftRunPort runs, UUID courseId) {
    if (courseId == null) {
      return runs.calibrationTarget().or(() -> runs.activeEvaluator(null));
    }
    // Sin el evaluador en uso (instalación nueva) queda el candidato.
    return runs.courseEvaluator(courseId).or(() -> runs.activeEvaluator(courseId)).or(runs::calibrationTarget);
  }
}
