package ar.edu.utn.frc.tup.piv.llm.provider;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import java.time.Duration;
import java.util.List;

/** The same agent turn for every adapter test: system, user, a tool call of the model and its result. */
public final class ToolConversationFixture {
  /** Settings shared by the fixture requests. */
  public static final InferenceSettings SETTINGS =
      new InferenceSettings("test", null, null, null, null, false, 64);

  private ToolConversationFixture() { }

  /** @return the tool offered to the model */
  public static ToolDefinition readFile() {
    return new ToolDefinition("read_file", "Reads a file",
        "{\"type\":\"object\",\"properties\":{\"path\":{\"type\":\"string\"}},\"required\":[\"path\"]}");
  }

  /** @return an invocation whose last turn answers a tool call, with the tool offered */
  public static ProviderInvocation invocation() {
    var call = new ToolCall("call_1", "read_file", "{\"path\":\"Main.java\"}");
    var conversation = List.of(
        ChatMessage.system("Be brief"),
        ChatMessage.user("Fix the bug"),
        ChatMessage.assistantToolUse("Let me look.", List.of(call)),
        ChatMessage.toolResult("call_1", "public class Main {}", false));
    return new ProviderInvocation("m", "Fix the bug", SETTINGS, Duration.ofSeconds(5), null, true, null)
        .withConversation(conversation, List.of(readFile()));
  }
}
