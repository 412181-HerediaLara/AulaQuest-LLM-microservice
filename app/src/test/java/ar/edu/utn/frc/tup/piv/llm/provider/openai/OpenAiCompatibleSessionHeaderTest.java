package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Recorder;
import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Replay;
import ar.edu.utn.frc.tup.piv.llm.provider.ToolConversationFixture;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleSessionHeaderTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String HEADER = "x-opencode-session";
  private static final String REPLY = "{\"choices\":[{\"message\":{\"content\":\"ok\"},"
      + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":1}}";
  private static final InferenceSettings SETTINGS = new InferenceSettings("test", null, null, null, null, false, 64);

  private static ProviderCredentialMaterial credential(boolean withHeader) {
    Map<String, String> publicFields = withHeader
        ? Map.of("baseUrl", "https://provider.invalid", "sessionHeader", HEADER)
        : Map.of("baseUrl", "https://provider.invalid");
    return new ProviderCredentialMaterial("openai", publicFields, Map.of("apiKey", "k"));
  }

  private static HttpRequest invoke(ProviderCredentialMaterial credential) {
    var captured = new ArrayList<HttpRequest>();
    new OpenAiCompatibleProviderAdapter(JSON, request -> {
      captured.add(request);
      return REPLY;
    }).invoke(credential, new ProviderInvocation("m", "hello", SETTINGS, Duration.ofSeconds(1)));
    return captured.get(0);
  }

  @Test
  void withoutSessionHeaderInvokeSendsOnlyAuthorizationContentTypeAndUserAgent() {
    var request = invoke(credential(false));
    var names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    names.addAll(request.headers().map().keySet());

    assertThat(names).containsExactlyInAnyOrder("Authorization", "Content-Type", "User-Agent");
    assertThat(request.headers().firstValue("User-Agent")).contains("tpi-llm/1.0");
  }

  @Test
  void withSessionHeaderInvokeSendsAFreshUuidPerRequest() {
    String first = invoke(credential(true)).headers().firstValue(HEADER).orElseThrow();
    String second = invoke(credential(true)).headers().firstValue(HEADER).orElseThrow();

    assertThat(UUID.fromString(first)).isNotNull();
    assertThat(UUID.fromString(second)).isNotNull();
    assertThat(first).isNotEqualTo(second);
  }

  @Test
  void withSessionHeaderStreamSendsItToo() {
    var replay = new Replay("openai/stream-tool-use.sse");
    new OpenAiCompatibleProviderAdapter(JSON, request -> "{}", replay).stream(credential(true),
        ToolConversationFixture.invocation(), new Recorder(), new StreamControl());

    List<String> values = replay.request().headers().allValues(HEADER);
    assertThat(values).hasSize(1);
    assertThat(UUID.fromString(values.get(0))).isNotNull();
  }
}
