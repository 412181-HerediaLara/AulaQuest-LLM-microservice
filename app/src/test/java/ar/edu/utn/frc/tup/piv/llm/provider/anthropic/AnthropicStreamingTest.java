package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderRequestBodies;
import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Recorder;
import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Replay;
import ar.edu.utn.frc.tup.piv.llm.provider.ToolConversationFixture;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AnthropicStreamingTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("anthropic", Map.of(), Map.of("apiKey", "k"));

  private static AnthropicProviderAdapter adapter(Replay replay) {
    return new AnthropicProviderAdapter(JSON, request -> "{}", replay);
  }

  @Test
  void streamsTextDeltasAssemblesToolCallsAndReportsUsage() {
    var replay = new Replay("anthropic/stream-tool-use.sse");
    var recorder = new Recorder();

    ProviderReply reply = adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(), recorder,
        new StreamControl());

    assertThat(recorder.deltas()).containsExactly("Reading ", "it.");
    assertThat(recorder.calls()).hasSize(1);
    assertThat(recorder.calls().get(0).id()).isEqualTo("toolu_1");
    assertThat(recorder.calls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\"}");
    assertThat(reply.text()).isEqualTo("Reading it.");
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.toolCalls()).isEqualTo(recorder.calls());
    assertThat(reply.reportedUsage().inputTokens()).isEqualTo(104);
    assertThat(reply.reportedUsage().outputTokens()).isEqualTo(15);
    assertThat(reply.reportedUsage().cacheReadTokens()).isEqualTo(100);
    assertThat(reply.providerFingerprint()).isEqualTo("claude-test");
    assertThat(recorder.usages()).containsExactly(reply.reportedUsage());
  }

  @Test
  void asksForAStreamedResponse() {
    var replay = new Replay("anthropic/stream-tool-use.sse");

    adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(), new Recorder(), new StreamControl());

    assertThat(ProviderRequestBodies.json(replay.request()).path("stream").asBoolean()).isTrue();
  }

  @Test
  void cancellingAbortsTheCallAndStopsReading() {
    var replay = new Replay("anthropic/stream-tool-use.sse");
    var control = new StreamControl();
    var recorder = new Recorder(delta -> control.cancel());

    assertThatThrownBy(() -> adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(),
        recorder, control)).isInstanceOf(StreamCancelledException.class);

    assertThat(replay.aborted()).isTrue();
    assertThat(recorder.deltas()).containsExactly("Reading ");
    assertThat(recorder.calls()).isEmpty();
  }

  @Test
  void anExpiredDeadlineFailsBeforeCallingTheProvider() {
    var replay = new Replay("anthropic/stream-tool-use.sse");
    var expired = new ProviderInvocation("m", "q", ToolConversationFixture.SETTINGS, Duration.ofSeconds(5),
        () -> Duration.ZERO);

    assertThatThrownBy(() -> adapter(replay).stream(CREDENTIAL, expired, new Recorder(), new StreamControl()))
        .isInstanceOf(InvocationDeadlineExceededException.class);

    assertThat(replay.request()).isNull();
  }

  @Test
  void aStreamErrorEventBecomesAClassifiedProviderFailure() {
    var failing = new Replay("anthropic/stream-error.sse");

    assertThatThrownBy(() -> adapter(failing).stream(CREDENTIAL, ToolConversationFixture.invocation(),
        new Recorder(), new StreamControl()))
        .isInstanceOf(ProviderException.class)
        .extracting(thrown -> ((ProviderException) thrown).metadata().category().name())
        .isEqualTo("CAPACITY_LIMITED");
  }

  @Test
  void theTextOnlyStreamStillWorksForExistingCallers() {
    var deltas = new java.util.ArrayList<String>();

    adapter(new Replay("anthropic/stream-tool-use.sse")).stream(CREDENTIAL, ToolConversationFixture.invocation(),
        deltas::add);

    assertThat(deltas).containsExactly("Reading ", "it.");
  }
}
