package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderRequestBodies;
import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Recorder;
import ar.edu.utn.frc.tup.piv.llm.provider.StreamTestSupport.Replay;
import ar.edu.utn.frc.tup.piv.llm.provider.ToolConversationFixture;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** La firma de razonamiento de Gemini 3+ viaja de la respuesta al historial siguiente. */
class GeminiThoughtSignatureTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "k"));

  /** Historial con una llamada del modelo y su resultado. */
  private static ProviderInvocation historyWith(ToolCall call) {
    var conversation = List.of(
        ChatMessage.user("Fix the bug"),
        ChatMessage.assistantToolUse("", List.of(call)),
        ChatMessage.toolResult(call.id(), "public class Main {}", false));
    return new ProviderInvocation("m", "Fix the bug", ToolConversationFixture.SETTINGS, Duration.ofSeconds(5),
        null, true, null).withConversation(conversation, List.of(ToolConversationFixture.readFile()));
  }

  private static JsonNode functionCallPart(HttpRequest request) {
    for (JsonNode content : ProviderRequestBodies.json(request).path("contents")) {
      for (JsonNode part : content.path("parts")) {
        if (part.has("functionCall")) {
          return part;
        }
      }
    }
    throw new AssertionError("no hay functionCall en el pedido");
  }

  @Test
  void mapperRemembersTheSignatureUnderTheProducedId() throws Exception {
    var signatures = new GeminiThoughtSignatures();
    JsonNode body = JSON.readTree(ProviderRequestBodies.fixture("gemini/tool-use-response-signed.json"));

    ProviderReply reply = ChatReplyMapper.map(body, signatures);

    assertThat(signatures.lookup(reply.toolCalls().get(0).id())).isEqualTo("sig-reply-1");
  }

  @Test
  void mapperIgnoresCallsWithoutSignature() throws Exception {
    var signatures = new GeminiThoughtSignatures();
    JsonNode body = JSON.readTree(ProviderRequestBodies.fixture("gemini/tool-use-response.json"));

    ProviderReply reply = ChatReplyMapper.map(body, signatures);

    assertThat(signatures.lookup(reply.toolCalls().get(0).id())).isNull();
  }

  @Test
  void streamParserRemembersTheSignatureAndTheNextRequestCarriesIt() {
    var replay = new Replay("gemini/stream-tool-use-signed.sse");
    var recorder = new Recorder();
    var adapter = new GeminiProviderAdapter(JSON, request -> "{}",
        GeminiModelCatalog.normalizeAllowed(null), replay);

    adapter.stream(CREDENTIAL, ToolConversationFixture.invocation(), recorder, new StreamControl());
    adapter.stream(CREDENTIAL, historyWith(recorder.calls().get(0)), new Recorder(), new StreamControl());

    JsonNode part = functionCallPart(replay.request());
    assertThat(part.path("thoughtSignature").asText()).isEqualTo("sig-stream-1");
    assertThat(part.path("functionCall").has("thoughtSignature")).isFalse();
  }

  @Test
  void roundTripSendsTheReceivedSignatureAsSiblingOfFunctionCall() {
    var captured = new ArrayList<HttpRequest>();
    var adapter = new GeminiProviderAdapter(JSON, request -> {
      captured.add(request);
      return ProviderRequestBodies.fixture("gemini/tool-use-response-signed.json");
    });

    ProviderReply reply = adapter.invoke(CREDENTIAL, ToolConversationFixture.invocation());
    adapter.invoke(CREDENTIAL, historyWith(reply.toolCalls().get(0)));

    JsonNode part = functionCallPart(captured.get(1));
    assertThat(part.path("thoughtSignature").asText()).isEqualTo("sig-reply-1");
    assertThat(part.path("functionCall").has("thoughtSignature")).isFalse();
  }

  @Test
  void blankSignatureInResponseUsesFallbackOnReplay() {
    assertResponseSignatureUsesFallback("\"   \"");
  }

  @Test
  void nullSignatureInResponseUsesFallbackOnReplay() {
    assertResponseSignatureUsesFallback("null");
  }

  private static void assertResponseSignatureUsesFallback(String signatureJson) {
    var captured = new ArrayList<HttpRequest>();
    var adapter = new GeminiProviderAdapter(JSON, request -> {
      captured.add(request);
      return ProviderRequestBodies.fixture("gemini/tool-use-response-signed.json")
          .replace("\"sig-reply-1\"", signatureJson);
    });

    ProviderReply reply = adapter.invoke(CREDENTIAL, ToolConversationFixture.invocation());
    adapter.invoke(CREDENTIAL, historyWith(reply.toolCalls().get(0)));

    assertThat(functionCallPart(captured.get(1)).path("thoughtSignature").asText())
        .isEqualTo(GeminiThoughtSignatures.SKIP_VALIDATOR);
  }

  @Test
  void unknownCallIdUsesTheDocumentedFallback() {
    var captured = new ArrayList<HttpRequest>();
    var adapter = new GeminiProviderAdapter(JSON, request -> {
      captured.add(request);
      return ProviderRequestBodies.fixture("gemini/tool-use-response.json");
    });

    adapter.invoke(CREDENTIAL, historyWith(new ToolCall("call_unknown_0", "read_file", "{}")));

    assertThat(functionCallPart(captured.get(0)).path("thoughtSignature").asText())
        .isEqualTo("skip_thought_signature_validator");
  }

  @Test
  void textOnlyTurnsCarryNoSignature() {
    var captured = new ArrayList<HttpRequest>();
    var adapter = new GeminiProviderAdapter(JSON, request -> {
      captured.add(request);
      return ProviderRequestBodies.fixture("gemini/tool-use-response.json");
    });
    var conversation = List.of(ChatMessage.user("Hi"), ChatMessage.assistant("Hello"), ChatMessage.user("Again"));
    var invocation = new ProviderInvocation("m", "Hi", ToolConversationFixture.SETTINGS, Duration.ofSeconds(5),
        null, true, null).withConversation(conversation, List.of());

    adapter.invoke(CREDENTIAL, invocation);

    assertThat(ProviderRequestBodies.json(captured.get(0)).toString()).doesNotContain("thoughtSignature");
  }

  @Test
  void cacheEvictsTheLeastRecentlyUsedEntryWhenFull() {
    var cache = new GeminiThoughtSignatures(2, Duration.ofHours(1), () -> 0L);
    cache.remember("a", "sa");
    cache.remember("b", "sb");
    cache.lookup("a");
    cache.remember("c", "sc");

    assertThat(cache.lookup("b")).isNull();
    assertThat(cache.lookup("a")).isEqualTo("sa");
    assertThat(cache.lookup("c")).isEqualTo("sc");
  }

  @Test
  void cacheDropsExpiredEntries() {
    var now = new AtomicLong();
    var cache = new GeminiThoughtSignatures(10, Duration.ofHours(2), now::get);
    cache.remember("a", "sa");

    now.set(Duration.ofHours(1).toNanos());
    assertThat(cache.lookup("a")).isEqualTo("sa");
    now.set(Duration.ofHours(2).toNanos());
    assertThat(cache.lookup("a")).isNull();
    assertThat(cache.lookupOrFallback("a")).isEqualTo(GeminiThoughtSignatures.SKIP_VALIDATOR);
  }
}
