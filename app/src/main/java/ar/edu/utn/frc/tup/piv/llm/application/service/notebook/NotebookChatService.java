package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Limpiar el chat de una conversación del cuaderno: borra sus mensajes y deja
 * la conversación, su selección de fuentes y su perfil. No devuelve las
 * preguntas ya gastadas de la cuota. La conversación por defecto es la que
 * comparte con la burbuja del agente. */
@Service
public class NotebookChatService {
  /** Historial del chat. */
  private final AgentChatPort chats;
  /** Dueño de cada conversación. */
  private final NotebookConversationService conversations;

  /** @param chatsParam historial del chat
   * @param conversationsParam dueño de cada conversación */
  public NotebookChatService(AgentChatPort chatsParam, NotebookConversationService conversationsParam) {
    this.chats = chatsParam;
    this.conversations = conversationsParam;
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación, o {@code null} para la más reciente
   * @return cuántos mensajes se borraron; 404 si la conversación no es suya */
  public int clear(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    UUID resolved = conversations.resolve(courseCohortId, student, conversationId);
    return chats.deleteMessages(courseCohortId, student.delegatedUserId(), resolved);
  }
}
