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

  /** Cuenta mensajes válidos del alumno en un desafío.
   * @param learnerId alumno
   * @param courseCohortId cohorte del curso
   * @param challengeId desafío
   * @param conversations repositorio de conversaciones para fallback
   * @return cantidad de mensajes válidos */
  default long countValidStudentMessagesForChallenge(
      UUID learnerId,
      UUID courseCohortId,
      UUID challengeId,
      ConversationRepository conversations) {
    if (learnerId == null || challengeId == null || conversations == null) {
      return 0L;
    }
    List<Conversation> convs = conversations.find(learnerId, courseCohortId, challengeId);
    return convs.stream()
        .mapToLong(c -> countValidTurnMessages(findByConversationId(c.id())))
        .sum();
  }

  private long countValidTurnMessages(List<Message> msgs) {
    long count = 0;
    for (int i = 0; i < msgs.size(); i++) {
      Message m = msgs.get(i);
      if (Message.ROL_ALUMNO.equals(m.rol()) && !isBlockedTurn(msgs, i, m)) {
        count++;
      }
    }
    return count;
  }

  private boolean isBlockedTurn(List<Message> msgs, int index, Message m) {
    if (Message.ORIGEN_GUARDARRAIL_ENTRADA.equals(m.origen())) {
      return true;
    }
    if (index + 1 < msgs.size()) {
      Message next = msgs.get(index + 1);
      return Message.ROL_TUTOR.equals(next.rol())
          && Message.ORIGEN_GUARDARRAIL_ENTRADA.equals(next.origen());
    }
    return false;
  }
}
