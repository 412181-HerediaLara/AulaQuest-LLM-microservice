package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.LocalDate;
import java.util.UUID;

/** Interacciones usadas por alumno, curso y período (V294). */
public interface InteractionUsagePort {

  /** Suma una de forma atómica solo si no pasa el límite.
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param periodStart primer día del período
   * @param limit interacciones por período
   * @return si se pudo sumar */
  boolean consume(UUID courseCohortId, UUID learnerId, LocalDate periodStart, int limit);

  /** Resta una, sin bajar de cero.
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param periodStart primer día del período */
  void release(UUID courseCohortId, UUID learnerId, LocalDate periodStart);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param periodStart primer día del período
   * @return cuántas usó en ese período */
  int used(UUID courseCohortId, UUID learnerId, LocalDate periodStart);
}
