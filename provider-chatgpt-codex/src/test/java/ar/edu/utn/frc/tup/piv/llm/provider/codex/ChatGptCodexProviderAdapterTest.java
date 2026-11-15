package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.provider.codex.CodexTestSupport.Replay;
import ar.edu.utn.frc.tup.piv.llm.provider.codex.CodexTestSupport.Recorder;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChatGptCodexProviderAdapterTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String BASE = "https://codex.invalid/backend-api/codex";

  private static ChatGptCodexProviderAdapter adapter(Replay replay) {
    return new ChatGptCodexProviderAdapter(JSON, replay);
  }

  private static ProviderCredentialMaterial credential() {
    return new ProviderCredentialMaterial(ChatGptCodexProviderAdapter.PROVIDER_KEY,
        Map.of(ChatGptCodexProviderAdapter.BASE_URL, BASE),
        Map.of(ChatGptCodexProviderAdapter.ACCESS_TOKEN, "access-token",
            ChatGptCodexProviderAdapter.ACCOUNT_ID, "account-1",
            ChatGptCodexProviderAdapter.REFRESH_TOKEN, "refresh-token",
            ChatGptCodexProviderAdapter.EXPIRES_AT, "1893456000000"));
  }

  private static ProviderInvocation invocation() {
    return new ProviderInvocation("gpt-5.6-luna", "synthetic-prompt",
        new InferenceSettings("test", null, null, null, null, false, 256), Duration.ofSeconds(3));
  }

  @Test
  void declaresTheSharedContractOfTheIntegration() {
    var descriptor = new ChatGptCodexProviderAdapter(JSON).descriptor();

    assertThat(descriptor.key()).isEqualTo("chatgpt-codex");
    assertThat(descriptor.displayName()).isEqualTo("ChatGPT (Codex)");
    assertThat(descriptor.capabilities().streaming()).isTrue();
    assertThat(descriptor.capabilities().tools()).isTrue();
    assertThat(descriptor.capabilities().modelDiscovery()).isFalse();
    List<CredentialField> fields = descriptor.credentialFields();
    assertThat(fields).extracting(CredentialField::key)
        .containsExactly("baseUrl", "accessToken", "refreshToken", "accountId", "expiresAt");
    assertThat(fields).filteredOn(field -> "baseUrl".equals(field.key()))
        .allSatisfy(field -> assertThat(field.secret()).isFalse());
    assertThat(fields).filteredOn(field -> !"baseUrl".equals(field.key()))
        .allSatisfy(field -> assertThat(field.secret()).isTrue());
  }

  @Test
  void validateOnlyChecksTheTokenAndTheAccount() {
    var adapter = new ChatGptCodexProviderAdapter(JSON);

    assertThatCode(() -> adapter.validate(credential())).doesNotThrowAnyException();

    assertThatThrownBy(() -> adapter.validate(new ProviderCredentialMaterial("chatgpt-codex", Map.of(),
        Map.of(ChatGptCodexProviderAdapter.ACCOUNT_ID, "account-1"))))
        .isInstanceOfSatisfying(ProviderException.class, error -> {
          assertThat(error.code()).isEqualTo("INVALID_CREDENTIAL");
          assertThat(error.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
        });

    assertThatThrownBy(() -> adapter.validate(new ProviderCredentialMaterial("chatgpt-codex", Map.of(),
        Map.of(ChatGptCodexProviderAdapter.ACCESS_TOKEN, "access-token"))))
        .isInstanceOfSatisfying(ProviderException.class, error -> {
          assertThat(error.code()).isEqualTo("INVALID_CREDENTIAL");
          assertThat(error.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
        });
  }

  @Test
  void discoverModelsIsEmptyBecauseTheAdminOwnsTheCatalog() {
    assertThat(new ChatGptCodexProviderAdapter(JSON).discoverModels(credential())).isEmpty();
  }

  @Test
  void invokeAccumulatesTheStreamAndSendsTheResponsesContract() {
    var replay = new Replay("codex/text.sse");

    ProviderReply reply = adapter(replay).invoke(credential(), invocation());

    assertThat(reply.text()).isEqualTo("Hola mundo");
    assertThat(reply.inputTokens()).isEqualTo(120);
    assertThat(reply.outputTokens()).isEqualTo(15);
    assertThat(reply.reportedUsage().cacheReadTokens()).isEqualTo(100);
    assertThat(reply.reportedUsage().reasoningTokens()).isEqualTo(4);
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.STOP);
    assertThat(replay.request().uri().toString()).isEqualTo(BASE + "/responses");
    assertThat(replay.request().headers().firstValue("Authorization")).contains("Bearer access-token");
    assertThat(replay.request().headers().firstValue("ChatGPT-Account-ID")).contains("account-1");
    assertThat(replay.request().headers().firstValue("originator")).contains("tpi-llm");
    assertThat(replay.request().headers().firstValue("Accept")).contains("text/event-stream");
    assertThat(replay.request().headers().firstValue("Content-Type")).contains("application/json");
    JsonNode body = CodexTestSupport.jsonBody(replay.request());
    assertThat(body.path("model").asText()).isEqualTo("gpt-5.6-luna");
    assertThat(body.has("store")).isTrue();
    assertThat(body.path("store").asBoolean()).isFalse();
    assertThat(body.path("stream").asBoolean()).isTrue();
    assertThat(body.path("instructions").asText()).isEqualTo("You are a helpful assistant.");
    assertThat(body.at("/input/0/role").asText()).isEqualTo("user");
    assertThat(body.at("/input/0/content/0/type").asText()).isEqualTo("input_text");
    assertThat(body.at("/input/0/content/0/text").asText()).isEqualTo("synthetic-prompt");
  }

  @Test
  void invokeReturnsTheToolCallsOfTheStream() {
    ProviderReply reply = adapter(new Replay("codex/tool-use.sse")).invoke(credential(), invocation());

    assertThat(reply.text()).isEqualTo("Reading it.");
    assertThat(reply.toolCalls()).hasSize(1);
    assertThat(reply.toolCalls().get(0).id()).isEqualTo("call_9");
    assertThat(reply.toolCalls().get(0).name()).isEqualTo("read_file");
    assertThat(reply.toolCalls().get(0).argumentsJson()).isEqualTo("{\"path\":\"Main.java\"}");
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
  }

  @Test
  void streamForwardsTextCallsAndUsage() {
    var recorder = new Recorder();

    ProviderReply reply = adapter(new Replay("codex/tool-use.sse"))
        .stream(credential(), invocation(), recorder, new StreamControl());

    assertThat(recorder.deltas()).containsExactly("Reading ", "it.");
    assertThat(recorder.calls()).hasSize(1);
    assertThat(recorder.usages()).hasSize(1);
    assertThat(recorder.usages().get(0).inputTokens()).isEqualTo(120);
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.TOOL_USE);
  }

  @Test
  void anIncompleteStreamKeepsTheLengthFinishReason() {
    ProviderReply reply = adapter(new Replay("codex/incomplete.sse")).invoke(credential(), invocation());

    assertThat(reply.text()).isEqualTo("Corte");
    assertThat(reply.finishReason()).isEqualTo(ProviderReply.FinishReason.LENGTH);
    assertThat(reply.inputTokens()).isEqualTo(10);
    assertThat(reply.outputTokens()).isEqualTo(20);
  }

  @Test
  void cancellingAbortsTheCall() {
    var control = new StreamControl();
    var replay = new Replay("codex/tool-use.sse");
    var recorder = new Recorder(delta -> control.cancel());

    assertThatThrownBy(() -> adapter(replay).stream(credential(), invocation(), recorder, control))
        .isInstanceOf(StreamCancelledException.class);
    assertThat(replay.aborted()).isTrue();
  }

  @Test
  void aFailedStreamBecomesASafeProviderFailure() {
    assertThatThrownBy(() -> adapter(new Replay("codex/failed.sse"))
        .stream(credential(), invocation(), new Recorder(), new StreamControl()))
        .isInstanceOfSatisfying(ProviderException.class, error -> {
          assertThat(error.code()).isEqualTo("PROVIDER_STREAM_FAILED");
          assertThat(error.category()).isEqualTo(ProviderFailureCategory.PROVIDER_FAILURE);
          assertThat(error.getMessage()).doesNotContain("upstream detail");
        });
  }

  @Test
  void anHttpFailureOfTheStreamIsNormalized() {
    var adapter = new ChatGptCodexProviderAdapter(JSON, (request, control) -> {
      throw ChatGptCodexFailureMapper.http(401, "");
    });

    assertThatThrownBy(() -> adapter.stream(credential(), invocation(), new Recorder(), new StreamControl()))
        .isInstanceOfSatisfying(ProviderException.class, error -> {
          assertThat(error.code()).isEqualTo("PROVIDER_AUTHENTICATION_FAILED");
          assertThat(error.category()).isEqualTo(ProviderFailureCategory.ACCESS_DENIED);
        });
  }
}
