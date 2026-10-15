package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Resuelve la versión de rúbrica de la calibración vigente de un intento. */
public interface CalibratedRubricPort {
  /** Busca la rúbrica de la calibración asignada al desafío; si no hay, la de la
   * calibración activa del curso. Solo cuentan calibraciones aprobadas.
   * @param challengeId desafío del intento, o null si el evento no lo trae
   * @param courseCohortId curso/cohorte del intento
   * @return versión de rúbrica de la calibración vigente, si existe */
  Optional<UUID> rubricVersionOf(UUID challengeId, UUID courseCohortId);
}
