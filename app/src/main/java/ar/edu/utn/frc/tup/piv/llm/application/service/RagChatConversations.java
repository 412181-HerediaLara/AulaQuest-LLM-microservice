package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Conversación del chat RAG: la resuelve por curso y alumno, arma su título y
 * aporta el historial reciente para el prompt. Separada de
 * {@link RagChatService} para que la orquestación no mezcle los caminos de
 * respuesta con la identidad de la conversación. */
final class RagChatConversations {
  /** Cantidad de mensajes recientes incluidos como historial en el prompt. */
  private static final int HISTORY_WINDOW = 4;

  /** Persistencia de conversaciones. */
  private final ConversationRepository conversations;
  /** Persistencia de mensajes. */
  private final MessageRepository messages;
  /** Documentos RAG, para el título cuando la consulta cita una sola fuente. */
  private final RagChatDocumentQueryPort documents;

  /** @param conversationsParam repositorio de conversaciones
   * @param messagesParam repositorio de mensajes
   * @param documentsParam documentos RAG de la cohorte */
  RagChatConversations(
      ConversationRepository conversationsParam,
      MessageRepository messagesParam,
      RagChatDocumentQueryPort documentsParam) {
    this.conversations = conversationsParam;
    this.messages = messagesParam;
    this.documents = documentsParam;
  }

  /** Única regla de propiedad de una conversación del chat: mismo curso y mismo
   * alumno. La usan la validación previa del pedido y la resolución, para que no
   * existan dos criterios distintos sobre quién puede continuar un historial.
   * @param conversation conversación encontrada
   * @param request pedido con la cohorte y el alumno esperados
   * @throws CodedException si la conversación pertenece a otro curso o alumno */
  static void requireOwnership(Conversation conversation, RagChatService.Request request) {
    if (!request.courseCohortId().equals(conversation.courseCohortId())
        || !Objects.equals(request.learnerId(), conversation.learnerId())) {
      throw new CodedException(
          CatalogCodes.LLM_CONVERSATION_COURSE_MISMATCH,
          "La conversación no pertenece al alumno y cohorte",
          Map.of("courseId", String.valueOf(request.courseCohortId())));
    }
  }

  /** @param request consulta con la conversación pedida, si la hay
   * @param docIds fuentes autorizadas de la consulta
   * @return la conversación indicada, o una nueva del alumno y la cohorte */
  Conversation resolve(RagChatService.Request request, List<UUID> docIds) {
    if (request.conversacionId() != null) {
      Optional<Conversation> existing = conversations.findById(request.conversacionId());
      if (existing.isPresent()) {
        requireOwnership(existing.get(), request);
        return existing.get();
      }
    }
    return conversations.save(nueva(request, docIds));
  }

  /** @param conversationId conversación a leer
   * @return la ventana de mensajes más recientes, en orden */
  List<Message> recentHistory(UUID conversationId) {
    List<Message> all = messages.findByConversationId(conversationId);
    return all.subList(Math.max(0, all.size() - HISTORY_WINDOW), all.size());
  }

  private Conversation nueva(RagChatService.Request request, List<UUID> docIds) {
    String titulo =
        docIds.size() == 1
            ? documents
                .findById(docIds.get(0))
                .map(RagDocument::fileName)
                .map(name -> "Tutoría: " + name)
                .orElse("Tutoría RAG")
            : "Tutoría Multi-Fuente (" + docIds.size() + " fuentes)";
    return Conversation.nueva(request.courseCohortId(), request.learnerId(), null, titulo);
  }
}
