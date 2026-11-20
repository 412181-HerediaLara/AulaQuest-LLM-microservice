package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Conversaciones del cuaderno del alumno, por curso (V272, V300). Todas son
 * filas: no hay una conversación implícita por defecto. */
public interface AgentChatConversationPort {

  /** @param id conversación
   * @param title título que ve el alumno
   * @param createdAt cuándo se creó
   * @param updatedAt cuándo tuvo su último turno, o se creó si no tiene ninguno
   * @param pinnedAt cuándo la fijó el alumno, o {@code null} */
  record Conversation(UUID id, String title, OffsetDateTime createdAt, OffsetDateTime updatedAt,
      OffsetDateTime pinnedAt) {
    /** Una conversación sin fijar.
     * @param idParam conversación
     * @param titleParam título
     * @param createdAtParam alta
     * @param updatedAtParam último turno */
    public Conversation(UUID idParam, String titleParam, OffsetDateTime createdAtParam,
        OffsetDateTime updatedAtParam) {
      this(idParam, titleParam, createdAtParam, updatedAtParam, null);
    }
  }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @return sus conversaciones, la de actividad más reciente primero */
  List<Conversation> list(UUID courseCohortId, UUID learnerId);

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @return la conversación con la actividad más reciente, si tiene alguna */
  Optional<Conversation> mostRecent(UUID courseCohortId, UUID learnerId);

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @param title título de la conversación nueva
   * @return la conversación creada */
  Conversation create(UUID courseCohortId, UUID learnerId, String title);

  /** @param id conversación
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @param title título nuevo
   * @return la conversación renombrada, o vacío si no es del alumno en ese curso */
  Optional<Conversation> rename(UUID id, UUID courseCohortId, UUID learnerId, String title);

  /** Fijar una ya fijada conserva cuándo se fijó; no cambia su actividad.
   * @param id conversación
   * @param owner cohorte y alumno dueño
   * @param pinned fijarla o quitarla de fijados
   * @return la conversación, o vacío si no es del alumno en ese curso */
  Optional<Conversation> pin(UUID id, Owner owner, boolean pinned);

  /** Borra la conversación con todos sus mensajes.
   * @param id conversación
   * @param courseCohortId cohorte
   * @param learnerId alumno dueño
   * @return {@code false} si no es del alumno en ese curso */
  boolean delete(UUID id, UUID courseCohortId, UUID learnerId);

  /** @param id conversación
   * @param courseCohortId cohorte
   * @param learnerId alumno
   * @return si la conversación existe y es del alumno en ese curso */
  boolean exists(UUID id, UUID courseCohortId, UUID learnerId);

  /** Transitorio: pasa a la conversación lo que una versión anterior a V300
   * dejó sin conversación en un deploy escalonado (mensajes y la selección, si
   * no tiene una). Se retira cuando no queden versiones anteriores desplegadas.
   * @param conversationId conversación que lo recibe
   * @param owner cohorte y alumno dueño
   * @return cuántos mensajes pasaron */
  int adoptLoose(UUID conversationId, Owner owner);

  /** Serializa los cambios de conversaciones del alumno en el curso hasta el
   * fin de la transacción; sin transacción el lock se suelta al instante.
   * @param courseCohortId cohorte
   * @param learnerId alumno */
  void lockOwner(UUID courseCohortId, UUID learnerId);

  /** @param courseCohortId cohorte
   * @param learnerId alumno */
  record Owner(UUID courseCohortId, UUID learnerId) { }
}
