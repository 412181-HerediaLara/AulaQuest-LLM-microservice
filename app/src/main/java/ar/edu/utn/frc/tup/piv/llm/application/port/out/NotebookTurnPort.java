package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Estado de cada pregunta del cuaderno (V282), para poder cancelarla aunque
 * el pedido llegue a otra réplica. Cancelar y terminar son dos cambios sobre
 * la misma fila, desde {@link Status#RUNNING}: gana el primero. */
public interface NotebookTurnPort {

  /** En qué está una pregunta. */
  enum Status {
    /** Se está respondiendo. */
    RUNNING,
    /** El alumno la canceló: no se procesa ni se guarda. */
    CANCELLED,
    /** Terminó y se guardó. */
    DONE
  }

  /** Registra que la pregunta empieza. Una clave ya terminada (porque se
   * limpió el chat) vuelve a empezar; una cancelada sigue cancelada.
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param key Idempotency-Key del turno
   * @return {@link Status#CANCELLED} si ya la canceló; si no, {@link Status#RUNNING} */
  Status begin(UUID courseCohortId, UUID learnerId, UUID key);

  /** @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param key Idempotency-Key del turno
   * @return si el alumno ya la canceló */
  boolean isCancelled(UUID courseCohortId, UUID learnerId, UUID key);

  /** Marca la pregunta como terminada si nadie la canceló antes.
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param key Idempotency-Key del turno
   * @return {@code false} si el alumno la había cancelado: no hay que guardarla */
  boolean complete(UUID courseCohortId, UUID learnerId, UUID key);

  /** Cancela la pregunta si todavía se está respondiendo, o deja registrada
   * la cancelación si la clave todavía no llegó.
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param key Idempotency-Key del turno
   * @return {@link Status#CANCELLED}, o {@link Status#DONE} si ya había terminado */
  Status cancel(UUID courseCohortId, UUID learnerId, UUID key);

  /** Toma la pregunta para responderla una sola vez, hasta que venza el plazo.
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param key Idempotency-Key del turno
   * @param lease cuánto dura la toma si el proceso muere sin soltarla
   * @return si la tomó */
  boolean claim(UUID courseCohortId, UUID learnerId, UUID key, java.time.Duration lease);

  /** Suelta la toma de una pregunta que falló, para poder reintentarla.
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param key Idempotency-Key del turno */
  void release(UUID courseCohortId, UUID learnerId, UUID key);
}
