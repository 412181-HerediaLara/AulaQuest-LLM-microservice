package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ContentBlock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Pure checks and measures of a step request: validation, size, the last
 * turn and the fingerprint. Tool results count like any other content. */
final class AssistantRequests {
  /** Initial capacity of the canonical text of a request. */
  private static final int CANONICAL_CAPACITY = 1024;
  /** Maximum length of the id of a turn. */
  private static final int MAX_TURN_ID = 128;
  /** Field of the messages in validation errors. */
  private static final String MESSAGES = "messages";

  private AssistantRequests() { }

  /** @param command request
   * @param settings limits, read at the level of the step
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     422 when the request is not valid */
  static void validate(AssistantStepService.Command command, AssistantSettings settings) {
    if (command.assistance() == null) {
      throw CatalogCodes.unprocessable("assistance es obligatorio", "assistance",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    AssistantSettings.StepCaps caps = settings.caps(command.assistance());
    List<ChatMessage> messages = command.messages();
    if (messages.size() > caps.maxMessages()) {
      throw CatalogCodes.unprocessable("messages supera el máximo de " + caps.maxMessages() + " mensajes",
          MESSAGES, CatalogCodes.VALIDATION_TOO_LONG,
          Map.of("max", caps.maxMessages(), "count", messages.size()));
    }
    if (messages.isEmpty() || !endsWithTurn(messages)) {
      throw CatalogCodes.unprocessable("messages debe terminar en un mensaje del usuario o un resultado de tool",
          MESSAGES, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("max", caps.maxMessages()));
    }
    int requestChars = chars(command);
    if (requestChars > caps.maxRequestChars()) {
      throw CatalogCodes.unprocessable("El pedido supera el tamaño máximo", MESSAGES,
          CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("max_chars", caps.maxRequestChars(), "chars", requestChars));
    }
    var context = command.context();
    if (context == null || context.attemptId() == null || context.studentId() == null) {
      throw CatalogCodes.unprocessable("attempt_context.attempt_id y student_id son obligatorios",
          "attempt_context", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (needsTurnId(context)) {
      throw CatalogCodes.unprocessable("attempt_context.turn_id es obligatorio con la key del alumno",
          "attempt_context.turn_id", CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (context.turnId() != null && context.turnId().length() > MAX_TURN_ID) {
      throw CatalogCodes.unprocessable("attempt_context.turn_id supera el largo máximo", "attempt_context.turn_id",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("max", MAX_TURN_ID));
    }
  }

  // A practice that froze a student-key mode never falls to the system
  // silently: it needs its turn.
  private static boolean needsTurnId(AssistantStepService.AttemptContext context) {
    boolean mode = StudentKeyRouting.STUDENT_THEN_SYSTEM.equals(context.studentKeyMode())
        || StudentKeyRouting.STUDENT_ONLY.equals(context.studentKeyMode());
    return StudentKeyRouting.PRACTICE.equals(context.attemptMode()) && mode
        && (context.turnId() == null || context.turnId().isBlank());
  }

  // The last message that is not a client note is a non-blank user message or a
  // tool result.
  private static boolean endsWithTurn(List<ChatMessage> messages) {
    ChatMessage last = lastTurn(messages);
    if (last == null) {
      return false;
    }
    return last.role() == ChatMessage.Role.TOOL
        || last.role() == ChatMessage.Role.USER && !last.text().isBlank();
  }

  /** @param messages conversation
   * @return the last message that is not a system note, or {@code null} */
  static ChatMessage lastTurn(List<ChatMessage> messages) {
    for (int index = messages.size() - 1; index >= 0; index--) {
      if (messages.get(index).role() != ChatMessage.Role.SYSTEM) {
        return messages.get(index);
      }
    }
    return null;
  }

  /** @param messages conversation
   * @return whether the request opens a turn, so it is not a tool result */
  static boolean startsNewTurn(List<ChatMessage> messages) {
    ChatMessage last = lastTurn(messages);
    return last == null || last.role() != ChatMessage.Role.TOOL;
  }

  /** @param messages conversation
   * @return text of the last user message, or empty */
  static String lastUserText(List<ChatMessage> messages) {
    for (int index = messages.size() - 1; index >= 0; index--) {
      if (messages.get(index).role() == ChatMessage.Role.USER) {
        return messages.get(index).text();
      }
    }
    return "";
  }

  /** @param command request
   * @return characters of every message: text, tool arguments and results */
  static int chars(AssistantStepService.Command command) {
    return command.messages().stream().mapToInt(message -> content(message).length()).sum();
  }

  /** @param command request
   * @return UTF-8 bytes of every message: text, tool arguments and results */
  static int bytes(AssistantStepService.Command command) {
    return command.messages().stream()
        .mapToInt(message -> content(message).getBytes(StandardCharsets.UTF_8).length).sum();
  }

  private static String content(ChatMessage message) {
    StringBuilder all = new StringBuilder(message.text());
    for (ContentBlock block : message.content()) {
      if (block instanceof ContentBlock.ToolUse use) {
        all.append(use.call().argumentsJson());
      } else if (block instanceof ContentBlock.ToolResult result) {
        all.append(result.content());
      }
    }
    return all.toString();
  }

  /** @param command request
   * @return SHA-256 of the request, tool results included */
  static String fingerprint(AssistantStepService.Command command) {
    var canonical = new StringBuilder(CANONICAL_CAPACITY).append(command.assistance()).append('|')
        .append(command.context().attemptId()).append('|').append(command.context().studentId());
    for (ChatMessage message : command.messages()) {
      canonical.append('|').append(message.role()).append(':').append(message.text())
          .append(message.toolCalls());
      message.content().stream().filter(ContentBlock.ToolResult.class::isInstance)
          .map(ContentBlock.ToolResult.class::cast)
          .forEach(result -> canonical.append("|result:").append(result.toolCallId()).append(':')
              .append(result.error()).append(':').append(result.content()));
    }
    command.tools().forEach(tool -> canonical.append("|tool:").append(tool.name()));
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
