package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import java.time.LocalDate;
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
   * @return el período al que se imputó, para devolverla */
  LocalDate consume(UUID courseCohortId, UUID learnerId, Lane lane);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param lane límite del curso o techo de la key propia
   * @param charged período al que se imputó; {@code null} no devuelve nada */
  void release(UUID courseCohortId, UUID learnerId, Lane lane, LocalDate charged);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @return cuánto usó del límite del curso, cuánto le queda y cuándo se restablece */
  Usage usage(UUID courseCohortId, UUID learnerId);

  /** @param limit interacciones por período
   * @param used usadas en el período
   * @param period DAILY, WEEKLY o MONTHLY
   * @param resetsAt cuándo empieza el período siguiente */
  record Usage(int limit, int used, String period, OffsetDateTime resetsAt) {
    /** @return las que le quedan, nunca negativo */
    public int remaining() {
      return Math.max(0, limit - used);
    }
  }
}
