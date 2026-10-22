package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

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
 * COMMUNITY_AGENT_MENTIONED} (AsyncAPI 9.11.0). Un payload que no cumple el
 * contrato no se adivina: se rechaza con su motivo. */
final class AgentMentionEventParser {
  /** Tope del texto de la mención. */
  static final int TEXT_MAX_CHARS = 4000;
  /** Tope de cada texto de fondo. */
  static final int BACKGROUND_MAX_CHARS = 2000;
  /** Tope de cada mensaje previo. */
  static final int MESSAGE_MAX_CHARS = 1000;
  /** Tope de mensajes previos. */
  static final int MAX_MESSAGES = 10;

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
    String text = text(payload, "text");
    if (contextId == null || messageId == null || text == null || text.length() > TEXT_MAX_CHARS) {
      return Parsed.rejected("sin context_id, message_id o text válido");
    }
    if (!isIsoInstant(text(payload, "mentioned_at"))) {
      return Parsed.rejected("mentioned_at no es una fecha ISO-8601");
    }
    MentionContext.Background background = background(payload.path("context"));
    if (background == null) {
      return Parsed.rejected("context fuera de los topes del contrato");
    }
    return new Parsed(new AgentMentionService.Request(requestId.toString(), course.toString(), contextId,
        text(payload, "sender_role"), sender.toString(), text,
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
        || messages.isArray() && messages.size() > MAX_MESSAGES) {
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
