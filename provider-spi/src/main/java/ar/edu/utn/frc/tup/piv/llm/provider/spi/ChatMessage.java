package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.List;

/** One message of a conversation, with the role every provider understands natively.
 * @param role who wrote it
 * @param content its parts, in order */
@SuppressWarnings("PMD.CommentSize")
public record ChatMessage(Role role, List<ContentBlock> content) {
  /** Who wrote a message. */
  public enum Role {
    /** Instructions of the platform; providers receive them out of band. */
    SYSTEM,
    /** The student, or text the client composed from the student's files. */
    USER,
    /** A previous answer of the model. */
    ASSISTANT,
    /** The result of a tool the model asked for. */
    TOOL
  }

  /** Makes the content immutable. */
  @SuppressWarnings("PMD.UnusedAssignment")
  public ChatMessage {
    if (role == null) {
      throw new IllegalArgumentException("A message needs a role");
    }
    content = content == null ? List.of() : List.copyOf(content);
  }

  /** @param text instructions
   * @return a system message */
  public static ChatMessage system(String text) {
    return new ChatMessage(Role.SYSTEM, List.of(new ContentBlock.Text(text)));
  }

  /** @param text what the user wrote
   * @return a user message */
  public static ChatMessage user(String text) {
    return new ChatMessage(Role.USER, List.of(new ContentBlock.Text(text)));
  }

  /** @param text what the model answered
   * @return an assistant message */
  public static ChatMessage assistant(String text) {
    return new ChatMessage(Role.ASSISTANT, List.of(new ContentBlock.Text(text)));
  }

  /** @param text text said before the calls, may be blank
   * @param calls tools the model asked for
   * @return an assistant message that carries tool calls */
  public static ChatMessage assistantToolUse(String text, List<ToolCall> calls) {
    var blocks = new java.util.ArrayList<ContentBlock>();
    if (text != null && !text.isBlank()) {
      blocks.add(new ContentBlock.Text(text));
    }
    calls.forEach(call -> blocks.add(new ContentBlock.ToolUse(call)));
    return new ChatMessage(Role.ASSISTANT, blocks);
  }

  /** @param toolCallId id of the call being answered
   * @param result result text
   * @param error whether the tool failed
   * @return a tool message */
  public static ChatMessage toolResult(String toolCallId, String result, boolean error) {
    return new ChatMessage(Role.TOOL, List.of(new ContentBlock.ToolResult(toolCallId, result, error)));
  }

  /** @return the text blocks joined with blank lines */
  public String text() {
    return content.stream().filter(ContentBlock.Text.class::isInstance)
        .map(block -> ((ContentBlock.Text) block).text())
        .collect(java.util.stream.Collectors.joining("\n\n"));
  }

  /** @return the tool calls this message carries */
  public List<ToolCall> toolCalls() {
    return content.stream().filter(ContentBlock.ToolUse.class::isInstance)
        .map(block -> ((ContentBlock.ToolUse) block).call()).toList();
  }
}
