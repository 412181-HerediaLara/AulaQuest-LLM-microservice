package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ContentBlock;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** A conversation with native roles that reaches the provider as is.
 * @param messages messages in order, the system instructions first
 * @param tools tools the model may ask for; empty for none
 * @param streaming how to stream the answer, or {@code null} to wait
 * @param cacheKey key of the calls sharing this prefix, or {@code null} */
public record AssistantConversation(List<ChatMessage> messages, List<ToolDefinition> tools,
    AssistantStreaming streaming, String cacheKey) {
  /** Keeps both lists immutable and non-null. */
  public AssistantConversation {
    messages = List.copyOf(Objects.requireNonNullElse(messages, List.of()));
    tools = List.copyOf(Objects.requireNonNullElse(tools, List.of()));
  }

  /** A conversation answered in one piece.
   * @param messagesParam messages in order, the system instructions first
   * @param toolsParam tools the model may ask for */
  public AssistantConversation(List<ChatMessage> messagesParam, List<ToolDefinition> toolsParam) {
    this(messagesParam, toolsParam, null, null);
  }

  /** A conversation without a prompt cache key.
   * @param messagesParam messages in order, the system instructions first
   * @param toolsParam tools the model may ask for
   * @param streamingParam how to stream the answer, or {@code null} to wait */
  public AssistantConversation(List<ChatMessage> messagesParam, List<ToolDefinition> toolsParam,
      AssistantStreaming streamingParam) {
    this(messagesParam, toolsParam, streamingParam, null);
  }

  /** @param key stable key of the calls sharing this prompt prefix
   * @return the same conversation carrying that key */
  public AssistantConversation withCacheKey(String key) {
    return new AssistantConversation(messages, tools, streaming, key);
  }

  /** @param streamingParam how to stream the answer
   * @return the same conversation, streamed */
  public AssistantConversation withStreaming(AssistantStreaming streamingParam) {
    return new AssistantConversation(messages, tools, streamingParam, cacheKey);
  }

  /** @return the text of the last user or tool turn, the logical user prompt */
  public String lastUserText() {
    for (int index = messages.size() - 1; index >= 0; index--) {
      var message = messages.get(index);
      if (message.role() == ChatMessage.Role.USER || message.role() == ChatMessage.Role.TOOL) {
        String text = message.role() == ChatMessage.Role.USER ? message.text() : "(tool result)";
        if (!text.isBlank()) {
          return text;
        }
      }
    }
    return "(conversation)";
  }

  /** @return every text that reaches the provider: messages, tool arguments
   *     and tool results, for the estimate of the input */
  public String allText() {
    return messages.stream().map(AssistantConversation::content).collect(Collectors.joining("\n"));
  }

  private static String content(ChatMessage message) {
    return message.content().stream().map(block -> switch (block) {
      case ContentBlock.Text text -> text.text();
      case ContentBlock.ToolUse use -> use.call().argumentsJson();
      case ContentBlock.ToolResult result -> result.content();
    }).collect(Collectors.joining("\n"));
  }
}
