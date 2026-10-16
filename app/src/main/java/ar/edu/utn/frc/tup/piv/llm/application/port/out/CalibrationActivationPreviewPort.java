package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import java.util.UUID;

/** Previsualiza los cambios de asignación al activar una calibración. */
public interface CalibrationActivationPreviewPort {
  /** Previews assignment migration to a candidate calibration.
   * @param courseId owning course
   * @param nextCalibrationId candidate calibration
   * @return migratable and locked challenges */
  CalibrationMigrationPreview preview(UUID courseId, UUID nextCalibrationId);
}
