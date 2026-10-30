package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.MentionContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.MentionSource;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Lee el payload de {@code CHAT_AGENT_MENTIONED} y {@code
 * COMMUNITY_AGENT_MENTIONED} (AsyncAPI 9.19.0). Un payload que no cumple el
 * contrato no se adivina: se rechaza con su motivo. */
final class AgentMentionEventParser {
  /** Tope del texto de la mención. */
  static final int TEXT_MAX_CHARS = AgentMentionLimits.TEXT_MAX_CHARS;
  /** Tope de cada texto de fondo. */
  static final int BACKGROUND_MAX_CHARS = AgentMentionLimits.BACKGROUND_MAX_CHARS;
  /** Tope de cada mensaje previo. */
  static final int MESSAGE_MAX_CHARS = AgentMentionLimits.MESSAGE_MAX_CHARS;
  /** Tope de mensajes previos. */
  static final int MAX_MESSAGES = AgentMentionLimits.MAX_MESSAGES;
  /** Tope de {@code context_id} (columna de V179). */
  static final int CONTEXT_ID_MAX_CHARS = AgentMentionLimits.CONTEXT_ID_MAX_CHARS;
  /** Tope del mensaje que disparó la mención (columna de V179). */
  static final int TRIGGER_MESSAGE_ID_MAX_CHARS = AgentMentionLimits.TRIGGER_MESSAGE_ID_MAX_CHARS;
  /** Tope de {@code sender_role} (columna de V65). */
  static final int SENDER_ROLE_MAX_CHARS = AgentMentionLimits.SENDER_ROLE_MAX_CHARS;

  private AgentMentionEventParser() { }

  /** @param request mención lista para resolver, o {@code null}
   * @param rejection motivo del rechazo, o {@code null} */
  record Parsed(AgentMentionService.Request request, String rejection) {
    static Parsed rejected(String reason) {
      return new Parsed(null, reason);
    }
  }

  /** @param payload nodo {@code payload} del envelope
   * @param source por dónde llegó
   * @return la mención o el motivo del rechazo */
  static Parsed parse(JsonNode payload, MentionSource source) {
    UUID requestId = uuid(payload, "request_id");
    UUID course = uuid(payload, "course_cohort_id");
    UUID sender = uuid(payload, "sender_user_id");
    if (requestId == null || course == null || sender == null) {
      return Parsed.rejected("sin request_id, course_cohort_id o sender_user_id UUID");
    }
    String type = text(payload, "context_type");
    boolean chat = source == MentionSource.CHAT_EVENT;
    if (type == null || !MentionContext.TYPES.contains(type)
        || chat != MentionContext.COURSE_CHANNEL.equals(type)) {
      return Parsed.rejected("context_type no corresponde al productor: " + type);
    }
    String contextId = text(payload, "context_id");
    String messageId = text(payload, "message_id");
    String role = text(payload, "sender_role");
    String text = text(payload, "text");
    if (contextId == null || messageId == null || role == null || text == null
        || contextId.length() > CONTEXT_ID_MAX_CHARS
        || messageId.length() > TRIGGER_MESSAGE_ID_MAX_CHARS
        || role.length() > SENDER_ROLE_MAX_CHARS
        || text.length() > TEXT_MAX_CHARS) {
      return Parsed.rejected("sin context_id, message_id, sender_role o text válido, o fuera de tope");
    }
    if (!isIsoInstant(text(payload, "mentioned_at"))) {
      return Parsed.rejected("mentioned_at no es una fecha ISO-8601");
    }
    MentionContext.Background background = background(payload.path("context"));
    if (background == null) {
      return Parsed.rejected("context fuera de los topes del contrato");
    }
    return new Parsed(new AgentMentionService.Request(requestId.toString(), course.toString(), contextId,
        role, sender.toString(), text,
        new MentionContext(source, type, contextId, messageId, background)), null);
  }

  private static MentionContext.Background background(JsonNode context) {
    if (context.isMissingNode() || context.isNull()) {
      return MentionContext.Background.EMPTY;
    }
    String title = text(context, "thread_title");
    String parent = text(context, "parent_text");
    JsonNode messages = context.path("recent_messages");
    if (tooLong(title, BACKGROUND_MAX_CHARS) || tooLong(parent, BACKGROUND_MAX_CHARS)
        || (!messages.isMissingNode() && !messages.isNull() && !messages.isArray())
        || (messages.isArray() && messages.size() > MAX_MESSAGES)) {
      return null;
    }
    List<MentionContext.PriorMessage> prior = new ArrayList<>();
    for (JsonNode message : messages) {
      String body = text(message, "text");
      if (tooLong(body, MESSAGE_MAX_CHARS)) {
        return null;
      }
      if (body != null) {
        prior.add(new MentionContext.PriorMessage(text(message, "role"), body));
      }
    }
    return new MentionContext.Background(title, parent, prior);
  }

  private static boolean tooLong(String value, int max) {
    return value != null && value.length() > max;
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() || value.asText().isBlank() ? null : value.asText();
  }

  private static UUID uuid(JsonNode node, String field) {
    String value = text(node, field);
    if (value == null) {
      return null;
    }
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  private static boolean isIsoInstant(String value) {
    if (value == null) {
      return false;
    }
    try {
      return Instant.parse(value) != null;
    } catch (DateTimeParseException notIso) {
      return false;
    }
  }
}
