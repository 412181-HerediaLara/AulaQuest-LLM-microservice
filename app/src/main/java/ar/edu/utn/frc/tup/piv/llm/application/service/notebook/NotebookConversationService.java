package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort.Conversation;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Conversaciones del cuaderno del alumno: separar por tema evita que una conversación
 * contamine a otra, porque el modelo lee solo los últimos mensajes de la que está abierta. La
 * de por defecto es implícita y no se gestiona acá. Una conversación ajena se trata como
 * inexistente. */
@Service
public class NotebookConversationService {
  /** Persistencia de las conversaciones. */
  private final AgentChatConversationPort conversations;

  /** @param conversationsParam persistencia de las conversaciones */
  public NotebookConversationService(AgentChatConversationPort conversationsParam) {
    this.conversations = conversationsParam;
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @return sus conversaciones, la de actividad más reciente primero */
  public List<Conversation> list(UUID courseCohortId, CallerIdentity student) {
    return conversations.list(courseCohortId, student.delegatedUserId());
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param title título de la conversación nueva
   * @return la conversación creada */
  public Conversation create(UUID courseCohortId, CallerIdentity student, String title) {
    return conversations.create(courseCohortId, student.delegatedUserId(), title.strip());
  }

  /** @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación
   * @param title título nuevo
   * @return la conversación renombrada */
  public Conversation rename(UUID courseCohortId, CallerIdentity student, UUID conversationId, String title) {
    return conversations.rename(conversationId, courseCohortId, student.delegatedUserId(), title.strip())
        .orElseThrow(NotebookConversationService::notFound);
  }

  /** Borra la conversación con todos sus mensajes.
   * @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación */
  public void delete(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    if (!conversations.delete(conversationId, courseCohortId, student.delegatedUserId())) {
      throw notFound();
    }
  }

  /** Corta con un 404 si la conversación no es del alumno en el curso.
   * @param courseCohortId curso
   * @param student alumno
   * @param conversationId conversación, o {@code null} para la de por defecto */
  public void requireOwned(UUID courseCohortId, CallerIdentity student, UUID conversationId) {
    if (conversationId != null && !conversations.exists(conversationId, courseCohortId, student.delegatedUserId())) {
      throw notFound();
    }
  }

  private static CodedException notFound() {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Conversación no encontrada");
  }
}
