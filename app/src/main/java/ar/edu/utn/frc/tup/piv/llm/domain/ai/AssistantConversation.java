package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import java.util.List;

/** A conversation with native roles that travels to the provider as is, instead of one flattened prompt.
 * @param messages messages in order, the system instructions first
 * @param tools tools the model may ask for; empty for none
 * @param streaming how to stream the answer, or {@code null} to wait for the whole answer */
@SuppressWarnings({"PMD.CommentSize", "PMD.UnusedAssignment"})
public record AssistantConversation(List<ChatMessage> messages, List<ToolDefinition> tools,
    AssistantStreaming streaming) {
  /** Keeps both lists immutable and non-null. */
  public AssistantConversation {
    messages = messages == null ? List.of() : List.copyOf(messages);
    tools = tools == null ? List.of() : List.copyOf(tools);
  }

  /** A conversation answered in one piece.
   * @param messagesParam messages in order, the system instructions first
   * @param toolsParam tools the model may ask for */
  public AssistantConversation(List<ChatMessage> messagesParam, List<ToolDefinition> toolsParam) {
    this(messagesParam, toolsParam, null);
  }

  /** @param streamingParam how to stream the answer
   * @return the same conversation, streamed */
  public AssistantConversation withStreaming(AssistantStreaming streamingParam) {
    return new AssistantConversation(messages, tools, streamingParam);
  }

  /** @return the text of the last user or tool turn, used as the logical user prompt; never blank */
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
}
