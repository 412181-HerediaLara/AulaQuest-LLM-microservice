package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.PendingEvaluationCount;
import java.util.UUID;

/** Conteo de los intentos de un curso que siguen sin nota (US #4996). */
public interface PendingEvaluationCountPort {
  /** @param courseCohortId cohorte del curso
   * @return cantidad de intentos sin nota y fecha del más antiguo */
  PendingEvaluationCount countFor(UUID courseCohortId);
}
