package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Quién paga una corrida de calibración: la organización (por defecto) o la
 * key personal del docente que la lanzó (fase 4c). */
public interface CalibrationRunFundingPort {
  /** Deja la corrida como pagada por la key del docente.
   * @param runId corrida recién creada
   * @param owner docente dueño de la key
   * @param termsVersion versión de los términos de uso de datos que aceptó */
  void markTeacherFunded(UUID runId, UUID owner, String termsVersion);

  /** @param runId corrida
   * @return el dueño de la key que la paga, si es una corrida pagada por el docente */
  Optional<TeacherFunding> teacherFunding(UUID runId);

  /** @param owner docente dueño de la key
   * @param termsVersion versión de los términos que aceptó al lanzar la corrida
   * @param deploymentId modelo de la key con el que corre la corrida */
  record TeacherFunding(UUID owner, String termsVersion, UUID deploymentId) { }
}
