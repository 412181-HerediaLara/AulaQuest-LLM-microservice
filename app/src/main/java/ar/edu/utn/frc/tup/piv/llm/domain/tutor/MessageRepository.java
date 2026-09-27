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
   * @param conversationId conversación cuyos mensajes se listan
   * @return los mensajes de la conversación, en orden cronológico
   */
  List<Message> findByConversationId(UUID conversationId);
}
