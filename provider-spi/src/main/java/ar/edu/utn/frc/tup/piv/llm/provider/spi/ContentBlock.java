package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** One part of a chat message: text, a tool request or a tool result. */
public sealed interface ContentBlock {
  /** Plain text.
   * @param text the text */
  record Text(String text) implements ContentBlock { }

  /** The model asked to run a tool.
   * @param call the requested call */
  record ToolUse(ToolCall call) implements ContentBlock { }

  /** The outcome of a tool the model asked for.
   * @param toolCallId id of the call this answers
   * @param content result text
   * @param error whether the tool failed */
  record ToolResult(String toolCallId, String content, boolean error) implements ContentBlock { }
}
