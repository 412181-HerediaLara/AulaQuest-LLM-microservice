package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Interacciones que le quedan a un alumno con el cuaderno de un curso: se
 * revisan antes de preguntar, se consumen al llamar al modelo y se devuelven
 * si la respuesta falla o se cancela. Con su propia key se cuentan aparte,
 * contra un techo antiabuso, sin créditos. */
public interface AgentChatAllowance {

  /** Corta antes de buscar nada si ya no le quedan.
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param lane límite del curso o techo de la key propia */
  void ensureAvailable(UUID courseCohortId, UUID learnerId, Lane lane);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param lane límite del curso o techo de la key propia
   * @return la fila que se cobró, para devolver esa misma */
  Slot consume(UUID courseCohortId, UUID learnerId, Lane lane);

  /** @param charged la fila que devolvió consume, o {@code null} */
  void release(Slot charged);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param lane límite del curso o techo de la key propia
   * @return cuánto usó, cuánto le queda y cuándo se restablece */
  Usage usage(UUID courseCohortId, UUID learnerId, Lane lane);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @return lo mismo, del límite del curso */
  default Usage usage(UUID courseCohortId, UUID learnerId) {
    return usage(courseCohortId, learnerId, Lane.COURSE);
  }

  /** @param limit interacciones por período
   * @param used usadas en el período
   * @param period DAILY, WEEKLY o MONTHLY
   * @param resetsAt cuándo empieza el período siguiente
   * @param lane COURSE o STUDENT_KEY */
  record Usage(int limit, int used, String period, OffsetDateTime resetsAt, Lane lane) {
    /** @return las que le quedan, nunca negativo */
    public int remaining() {
      return Math.max(0, limit - used);
    }
  }
}
