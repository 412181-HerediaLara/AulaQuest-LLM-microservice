package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.LocalDate;
import java.util.UUID;

/** Interacciones usadas por alumno, curso, período y carril (V294). Una fila
 * de otra organización no se toca: corta con 404, nunca como límite agotado. */
public interface InteractionUsagePort {

  /** Qué se cuenta. */
  enum Lane {
    /** El límite que fija el docente, con la key del curso. */
    COURSE,
    /** El techo antiabuso de quien responde con su propia key. */
    STUDENT_KEY
  }

  /** Suma una de forma atómica solo si no pasa el límite.
   * @param slot curso, alumno, período y carril
   * @param limit interacciones por período
   * @return si se pudo sumar */
  boolean consume(Slot slot, int limit);

  /** Resta una, sin bajar de cero.
   * @param slot curso, alumno, período y carril */
  void release(Slot slot);

  /** @param slot curso, alumno, período y carril
   * @return cuántas usó */
  int used(Slot slot);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param period DAILY, WEEKLY o MONTHLY
   * @param periodStart primer día del período
   * @param lane qué se cuenta */
  record Slot(UUID courseCohortId, UUID learnerId, String period, LocalDate periodStart, Lane lane) { }
}
