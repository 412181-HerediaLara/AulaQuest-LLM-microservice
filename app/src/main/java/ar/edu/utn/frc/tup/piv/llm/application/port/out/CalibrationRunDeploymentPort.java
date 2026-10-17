package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Modelo con el que corrió una calibración y su calibración base (ADR-018, D-4). */
public interface CalibrationRunDeploymentPort {
  /** @param courseId curso dueño de la corrida
   * @param runId corrida de calibración
   * @return el modelo calibrado, si la corrida es del curso */
  Optional<UUID> deployment(UUID courseId, UUID runId);

  /** @param deploymentId modelo
   * @return si el modelo aprobó la calibración base de la plataforma */
  boolean hasPassedBaseCalibration(UUID deploymentId);
}
