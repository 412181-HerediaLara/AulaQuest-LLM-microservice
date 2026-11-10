package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Recorder;
import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Replay;
import ar.edu.utn.frc.tup.piv.llm.provider.ToolConversationFixture;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GeminiStreamingTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "k"));

  private static GeminiProviderAdapter adapter(Replay replay) {
    return new GeminiProviderAdapter(JSON, request -> "{}",
        GeminiModelCatalog.normalizeAllowed(null), replay);
  }

  @Test
  void streamsTextAndWholeFunctionCalls() {
    var replay = new Replay("gemini/stream-tool-use.sse");
    var recorder = new Recorder();

    ProviderReply reply = adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(), recorder,
        new StreamControl());

    assertThat(recorder.deltas()).containsExactly("Reading ", "it.");
    assertThat(recorder.calls()).hasSize(1);
    assertThat(recorder.calls().get(0).id()).startsWith("call_").endsWith("_0");
    assertThat(recorder.calls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\"}");
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.reportedUsage().inputTokens()).isEqualTo(120);
    assertThat(reply.reportedUsage().outputTokens()).isEqualTo(15);
    assertThat(reply.reportedUsage().cacheReadTokens()).isEqualTo(100);
    assertThat(reply.providerFingerprint()).isEqualTo("g-1");
  }

  @Test
  void callsTheSseVariantOfTheGenerationMethod() {
    var replay = new Replay("gemini/stream-tool-use.sse");

    adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(), new Recorder(), new StreamControl());

    assertThat(replay.request().uri().toString()).endsWith(":streamGenerateContent?alt=sse");
  }

  @Test
  void cancellingAbortsTheCall() {
    var replay = new Replay("gemini/stream-tool-use.sse");
    var control = new StreamControl();
    var recorder = new Recorder(delta -> control.cancel());

    assertThatThrownBy(() -> adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(), recorder,
        control)).isInstanceOf(StreamCancelledException.class);

    assertThat(replay.aborted()).isTrue();
  }

  @Test
  void aSafetyBlockFailsLikeTheNonStreamingCall() {
    var blocked = new Replay("gemini/stream-blocked.sse");

    assertThatThrownBy(() -> adapter(blocked).stream(CREDENTIAL, ToolConversationFixture.invocation(),
        new Recorder(), new StreamControl()))
        .isInstanceOf(ProviderException.class)
        .extracting(thrown -> ((ProviderException) thrown).code()).isEqualTo("CONTENT_BLOCKED");
  }

  @Test
  void aStreamWithoutAnyContentIsAnEmptyResponse() {
    var empty = new Replay("gemini/stream-empty.sse");

    assertThatThrownBy(() -> adapter(empty).stream(CREDENTIAL, ToolConversationFixture.invocation(),
        new Recorder(), new StreamControl()))
        .isInstanceOf(ProviderException.class)
        .extracting(thrown -> ((ProviderException) thrown).code()).isEqualTo("EMPTY_RESPONSE");
  }

  @Test
  void declaresRealStreaming() {
    assertThat(adapter(new Replay("gemini/stream-tool-use.sse")).descriptor().capabilities().streaming()).isTrue();
  }
}
