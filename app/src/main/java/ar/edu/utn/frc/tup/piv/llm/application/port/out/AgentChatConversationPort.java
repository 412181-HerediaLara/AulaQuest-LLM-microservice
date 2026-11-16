package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Conversaciones del cuaderno del alumno, por curso (V267). La conversación por defecto es
 * implícita: no tiene fila y agrupa los mensajes sin {@code conversation_id}. */
public interface AgentChatConversationPort {

  /** @param id conversación
   * @param title título que ve el alumno
   * @param createdAt cuándo se creó
   * @param updatedAt cuándo tuvo su último turno, o se creó si no tiene ninguno */
  record Conversation(UUID id, String title, OffsetDateTime createdAt, OffsetDateTime updatedAt) { }

  /** @param courseCohortId cohorte
   * @param learnerId alumno
   * @return sus conversaciones, la de actividad más reciente primero */
  List<Conversation> list(UUID courseCohortId, UUID learnerId);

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
}
