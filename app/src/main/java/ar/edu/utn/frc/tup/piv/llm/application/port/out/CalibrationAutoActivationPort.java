package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Activa sola la calibración de curso que terminó aprobada. */
public interface CalibrationAutoActivationPort {
  /** Activa la corrida como calibración vigente del curso, sin migrar desafíos,
   * si las skills del curso no cambiaron desde que corrió.
   * @param courseId curso propietario de la corrida
   * @param runId corrida aprobada
   * @return true si quedó activada; false si estaba desactualizada por skills
   */
  boolean activateIfCurrent(UUID courseId, UUID runId);
}
