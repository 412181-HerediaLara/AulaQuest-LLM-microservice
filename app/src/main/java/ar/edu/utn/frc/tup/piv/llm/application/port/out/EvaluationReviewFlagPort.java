package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.UUID;

/** Marca de revisión de un intento: las señales de intento de influir en la
 * nota detectadas en su transcripción (US #5002). */
public interface EvaluationReviewFlagPort {
  /** Guarda la marca del intento. Si ya tenía una, no cambia nada.
   * @param attemptId intento marcado
   * @param courseCohortId cohorte del intento
   * @param signals nombres de las señales detectadas; nunca vacío */
  void flag(UUID attemptId, UUID courseCohortId, List<String> signals);
}
