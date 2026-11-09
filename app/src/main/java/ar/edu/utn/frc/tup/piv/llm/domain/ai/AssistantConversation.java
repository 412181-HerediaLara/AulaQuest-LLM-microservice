package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import java.util.List;

/** A conversation with native roles that travels to the provider as is, instead of one flattened prompt.
 * @param messages messages in order, the system instructions first
 * @param tools tools the model may ask for; empty for none */
public record AssistantConversation(List<ChatMessage> messages, List<ToolDefinition> tools) {
  /** Keeps both lists immutable and non-null. */
  public AssistantConversation {
    messages = messages == null ? List.of() : List.copyOf(messages);
    tools = tools == null ? List.of() : List.copyOf(tools);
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
