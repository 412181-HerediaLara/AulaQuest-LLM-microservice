package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Consulta el alcance de una evaluación diferida desde la persistencia propia. */
public interface DeferredEvaluationScopePort {

  /** @param attemptId identificador del intento diferido
   * @return cohorte persistida para ese intento, si existe */
  Optional<UUID> findCourseCohortId(UUID attemptId);
}
