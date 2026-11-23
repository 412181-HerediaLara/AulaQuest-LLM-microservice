package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Recorder;
import ar.edu.utn.frc.tup.piv.llm.provider.ToolConversationFixture;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.HttpStreamTransport;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCallMarkupEvents;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tool calls leaked as text markup must become structured calls or a retryable failure, never text. */
class OpenAiCompatibleToolMarkupTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ProviderCredentialMaterial CREDENTIAL = new ProviderCredentialMaterial("openai",
      Map.of("baseUrl", "https://provider.invalid"), Map.of("apiKey", "k"));
  private static final String DSML = "<｜DSML｜function_calls>\n<｜DSML｜invoke name=\"read_file\">\n"
      + "<｜DSML｜parameter name=\"path\" string=\"true\">Main.java</｜DSML｜parameter>\n"
      + "</｜DSML｜invoke>\n</｜DSML｜function_calls>";

  private final List<ToolCallMarkupEvents.Event> events = new ArrayList<>();

  @BeforeEach
  void listen() {
    ToolCallMarkupEvents.register(events::add);
  }

  @AfterEach
  void stopListening() {
    ToolCallMarkupEvents.register(null);
  }

  private static String body(String content) throws Exception {
    return JSON.writeValueAsString(Map.of("choices", List.of(Map.of(
        "message", Map.of("role", "assistant", "content", content), "finish_reason", "stop"))));
  }

  private static ProviderReply invoke(String content, ProviderInvocation invocation) throws Exception {
    String body = body(content);
    return new OpenAiCompatibleProviderAdapter(JSON, request -> body).invoke(CREDENTIAL, invocation);
  }

  private static ProviderInvocation withoutTools() {
    return ToolConversationFixture.invocation()
        .withConversation(ToolConversationFixture.invocation().messages(), List.of());
  }

  @Test
  void jsonReplyWithMarkupBecomesAToolUseReply() throws Exception {
    ProviderReply reply = invoke("Let me read it.\n" + DSML, ToolConversationFixture.invocation());

    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.text()).isEqualTo("Let me read it.");
    assertThat(reply.toolCalls()).hasSize(1);
    assertThat(reply.toolCalls().get(0).name()).isEqualTo("read_file");
    assertThat(reply.toolCalls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\"}");
    assertThat(events).singleElement().satisfies(event -> {
      assertThat(event.outcome()).isEqualTo(ToolCallMarkupEvents.Outcome.NORMALIZED);
      assertThat(event.dialect()).isEqualTo("dsml");
      assertThat(event.model()).isEqualTo("m");
      assertThat(event.provider()).isEqualTo("openai-compatible");
    });
  }

  @Test
  void jsonReplyWithUnreadableMarkupFailsAsARetryableProviderFailure() {
    String truncated = DSML.substring(0, DSML.indexOf("Main.java") + 4);

    assertThatThrownBy(() -> invoke(truncated, ToolConversationFixture.invocation()))
        .isInstanceOfSatisfying(ProviderException.class, failure -> {
          assertThat(failure.code()).isEqualTo("TOOL_CALL_MARKUP_UNPARSED");
          assertThat(failure.category()).isEqualTo(ProviderFailureCategory.PROVIDER_FAILURE);
          assertThat(failure.getMessage()).doesNotContain("DSML");
        });
    assertThat(events).singleElement().satisfies(
        event -> assertThat(event.outcome()).isEqualTo(ToolCallMarkupEvents.Outcome.UNPARSED));
  }

  @Test
  void jsonReplyWithNativeCallsAndMarkupKeepsTheNativeCallsAndStripsTheMarkup() throws Exception {
    String body = JSON.writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of(
        "role", "assistant", "content", "Let me read it.\n" + DSML,
        "tool_calls", List.of(Map.of("id", "call_native", "type", "function", "function",
            Map.of("name", "read_file", "arguments", "{\"path\":\"Main.java\"}")))),
        "finish_reason", "tool_calls"))));

    ProviderReply reply = new OpenAiCompatibleProviderAdapter(JSON, request -> body)
        .invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(reply.text()).isEqualTo("Let me read it.").doesNotContain("DSML");
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.toolCalls()).singleElement().satisfies(call -> assertThat(call.id()).isEqualTo("call_native"));
    assertThat(events).isEmpty();
  }

  @Test
  void jsonReplyWithNativeCallsKeepsPlainContentUntouched() throws Exception {
    String body = JSON.writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of(
        "role", "assistant", "content", "Reading <b>now</b>",
        "tool_calls", List.of(Map.of("id", "c1", "type", "function", "function",
            Map.of("name", "read_file", "arguments", "{}")))), "finish_reason", "tool_calls"))));

    ProviderReply reply = new OpenAiCompatibleProviderAdapter(JSON, request -> body)
        .invoke(CREDENTIAL, ToolConversationFixture.invocation());

    assertThat(reply.text()).isEqualTo("Reading <b>now</b>");
    assertThat(reply.toolCalls()).hasSize(1);
  }

  @Test
  void markupIsLeftAloneWhenNoToolWasOffered() throws Exception {
    ProviderReply reply = invoke(DSML, withoutTools());

    assertThat(reply.text()).isEqualTo(DSML);
    assertThat(reply.toolCalls()).isEmpty();
    assertThat(events).isEmpty();
  }

  @Test
  void streamHoldsBackMarkupAndEmitsTheCallAtTheEnd() {
    var recorder = new Recorder();
    ProviderReply reply = stream(recorder, "Let me ", "read it.\n<｜DS",
        "ML｜function_calls>\n<｜DSML｜invoke name=\"read_file\">",
        "<｜DSML｜parameter name=\"path\" string=\"true\">Main.java</｜DSML｜parameter></｜DSML｜invoke>",
        "</｜DSML｜function_calls>");

    assertThat(String.join("", recorder.deltas())).isEqualTo("Let me read it.\n");
    assertThat(recorder.deltas()).noneMatch(delta -> delta.contains("DSML"));
    assertThat(recorder.calls()).hasSize(1);
    assertThat(recorder.calls().get(0).name()).isEqualTo("read_file");
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.text()).isEqualTo("Let me read it.\n");
    assertThat(reply.toolCalls()).hasSize(1);
  }

  @Test
  void streamFailsWithoutEmittingTruncatedMarkup() {
    var recorder = new Recorder();

    assertThatThrownBy(() -> stream(recorder,
        "Working. <｜DSML｜function_calls><｜DSML｜invoke name=\"read_file\">",
        "<｜DSML｜parameter name=\"path\" string=\"true\">Ma"))
        .isInstanceOfSatisfying(ProviderException.class,
            failure -> assertThat(failure.code()).isEqualTo("TOOL_CALL_MARKUP_UNPARSED"));
    assertThat(String.join("", recorder.deltas())).isEqualTo("Working. ");
    assertThat(recorder.calls()).isEmpty();
  }

  @Test
  void streamFlushesAHeldPrefixThatNeverBecameMarkup() {
    var recorder = new Recorder();

    ProviderReply reply = stream(recorder, "a < b and <tool", "s are fun");

    assertThat(String.join("", recorder.deltas())).isEqualTo("a < b and <tools are fun");
    assertThat(reply.text()).isEqualTo("a < b and <tools are fun");
    assertThat(reply.toolCalls()).isEmpty();
  }

  @Test
  void streamFlushesAPrefixHeldAtTheVeryEnd() {
    var recorder = new Recorder();

    ProviderReply reply = stream(recorder, "x <｜DS");

    assertThat(reply.text()).isEqualTo("x <｜DS");
  }

  @Test
  void streamPrefersNativeToolCallsOverDuplicatedMarkup() {
    var recorder = new Recorder();
    String[] chunks = {
        sse("{\"choices\":[{\"delta\":{\"content\":\"" + escape(DSML) + "\"}}]}"),
        sse("{\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_9\",\"function\":"
            + "{\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\\\"A\\\"}\"}}]}}]}"),
        sse("{\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}"), "data: [DONE]"};
    ProviderReply reply = run(recorder, chunks);

    assertThat(reply.toolCalls()).singleElement().satisfies(call -> assertThat(call.id()).isEqualTo("call_9"));
    assertThat(recorder.deltas()).isEmpty();
  }

  private ProviderReply stream(Recorder recorder, String... contents) {
    List<String> chunks = new ArrayList<>();
    for (String content : contents) {
      chunks.add(sse("{\"choices\":[{\"delta\":{\"content\":\"" + escape(content) + "\"}}]}"));
    }
    chunks.add(sse("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}"));
    chunks.add("data: [DONE]");
    return run(recorder, chunks.toArray(String[]::new));
  }

  private ProviderReply run(Recorder recorder, String... chunks) {
    HttpStreamTransport transport = (request, control) -> Stream.of(String.join("\n\n", chunks) + "\n\n")
        .flatMap(String::lines);
    return new OpenAiCompatibleProviderAdapter(JSON, request -> "{}", transport)
        .stream(CREDENTIAL, ToolConversationFixture.invocation(), recorder, new StreamControl());
  }

  private static String sse(String data) {
    return "data: " + data;
  }

  private static String escape(String text) {
    return text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
  }
}
