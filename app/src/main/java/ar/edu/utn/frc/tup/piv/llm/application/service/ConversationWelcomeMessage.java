package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Conversation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.Message;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Persists and retrieves the tutor's first, static welcome message. */
final class ConversationWelcomeMessage {
  /** Logs best-effort failures without failing conversation creation. */
  private static final Logger LOG = LoggerFactory.getLogger(ConversationWelcomeMessage.class);

  private ConversationWelcomeMessage() { }

  static Message create(
      TutorWelcome welcome, MessageRepository messages, Conversation conversation,
      CallerIdentity actor, UUID courseSectionId, String language) {
    String traceId = actor != null ? actor.traceId() : null;
    try {
      String text = welcome.message(conversation.courseCohortId(), courseSectionId, language);
      if (text == null) {
        return null;
      }
      Message greeting = Message.deTutor(
          conversation.id(), text, null,
          new Message.AuditMetadata(null, traceId, null, null, null, null));
      return messages.save(greeting);
    } catch (RuntimeException failure) {
      LOG.warn("Tutor: conversación {} creada sin bienvenida", conversation.id(), failure);
      return null;
    }
  }

  // Only the first persisted message can be the welcome; later tutor messages
  // without an origin may have come from other paths.
  static Message saved(MessageRepository messages, UUID conversationId) {
    List<Message> conversationMessages = messages.findByConversationId(conversationId);
    if (conversationMessages.isEmpty()) {
      return null;
    }
    Message first = conversationMessages.getFirst();
    return Message.ROL_TUTOR.equals(first.rol()) && first.origen() == null ? first : null;
  }
}
