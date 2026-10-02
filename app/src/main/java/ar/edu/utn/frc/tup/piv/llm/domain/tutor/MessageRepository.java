package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import java.util.List;
import java.util.UUID;

/** Puerto de repositorio de dominio para los mensajes de una conversación. */
public interface MessageRepository {

  /**
   * @param message mensaje a persistir
   * @return el mensaje persistido
   */
  Message save(Message message);

  /**
   * Persiste múltiples mensajes en orden.
   * @param messages mensajes a persistir
   * @return los mensajes persistidos
   */
  default List<Message> saveAll(List<Message> messages) {
    if (messages != null) {
      for (Message m : messages) {
        save(m);
      }
    }
    return messages;
  }

  /**
   * @param conversationId conversación cuyos mensajes se listan
   * @return los mensajes de la conversación, en orden cronológico
   */
  List<Message> findByConversationId(UUID conversationId);

  /**
   * @param conversationId conversación cuyos mensajes recientes se consultan
   * @param limit cantidad máxima de mensajes a obtener
   * @return los últimos mensajes de la conversación, en orden cronológico
   */
  default List<Message> findRecentByConversationId(UUID conversationId, int limit) {
    List<Message> all = findByConversationId(conversationId);
    return all.subList(Math.max(0, all.size() - limit), all.size());
  }

  /**
   * @param attemptId intento asociado a los mensajes
   * @return los mensajes asociados a ese intento en orden cronológico
   */
  default List<Message> findByAttemptId(UUID attemptId) {
    return List.of();
  }
}
