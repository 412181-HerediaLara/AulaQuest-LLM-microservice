package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderRequestBodies;
import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Recorder;
import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Replay;
import ar.edu.utn.frc.tup.piv.llm.provider.ToolConversationFixture;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleStreamingTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ProviderCredentialMaterial CREDENTIAL = new ProviderCredentialMaterial("openai",
      Map.of("baseUrl", "https://provider.invalid"), Map.of("apiKey", "k"));

  private static OpenAiCompatibleProviderAdapter adapter(Replay replay) {
    return new OpenAiCompatibleProviderAdapter(JSON, request -> "{}", replay);
  }

  @Test
  void streamsTextAndAssemblesToolCallArgumentsFromDeltas() {
    var replay = new Replay("openai/stream-tool-use.sse");
    var recorder = new Recorder();

    ProviderReply reply = adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(), recorder,
        new StreamControl());

    assertThat(recorder.deltas()).containsExactly("Reading ", "it.");
    assertThat(recorder.calls()).hasSize(1);
    assertThat(recorder.calls().get(0).id()).isEqualTo("call_9");
    assertThat(recorder.calls().get(0).name()).isEqualTo("read_file");
    assertThat(recorder.calls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\"}");
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
    assertThat(reply.reportedUsage().inputTokens()).isEqualTo(120);
    assertThat(reply.reportedUsage().outputTokens()).isEqualTo(15);
    assertThat(reply.reportedUsage().cacheReadTokens()).isEqualTo(100);
  }

  @Test
  void requestsAStreamWithUsage() {
    var replay = new Replay("openai/stream-tool-use.sse");

    adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(), new Recorder(), new StreamControl());

    var body = ProviderRequestBodies.json(replay.request());
    assertThat(body.path("stream").asBoolean()).isTrue();
    assertThat(body.at("/stream_options/include_usage").asBoolean()).isTrue();
  }

  @Test
  void cancellingAbortsTheCall() {
    var replay = new Replay("openai/stream-tool-use.sse");
    var control = new StreamControl();
    var recorder = new Recorder(delta -> control.cancel());

    assertThatThrownBy(() -> adapter(replay).stream(CREDENTIAL, ToolConversationFixture.invocation(), recorder,
        control)).isInstanceOf(StreamCancelledException.class);

    assertThat(replay.aborted()).isTrue();
    assertThat(recorder.deltas()).containsExactly("Reading ");
  }

  @Test
  void declaresRealStreaming() {
    assertThat(adapter(new Replay("openai/stream-tool-use.sse")).descriptor().capabilities().streaming()).isTrue();
  }
}
