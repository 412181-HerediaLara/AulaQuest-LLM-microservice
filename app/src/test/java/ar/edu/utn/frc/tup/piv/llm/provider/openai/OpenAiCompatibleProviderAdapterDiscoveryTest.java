package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenAiCompatibleProviderAdapterDiscoveryTest {
  private static final ProviderCredentialMaterial GROQ = new ProviderCredentialMaterial(
      "openai-compatible",
      Map.of("baseUrl", "https://api.groq.com/openai/v1"),
      Map.of("apiKey", "synthetic-key"));

  private static ProviderCredentialMaterial credentialFor(String baseUrl) {
    return new ProviderCredentialMaterial(
        "openai-compatible", Map.of("baseUrl", baseUrl), Map.of("apiKey", "synthetic-key"));
  }

  private static OpenAiCompatibleProviderAdapter catalogWithWindows(
      Consumer<com.fasterxml.jackson.databind.node.ArrayNode> data) {
    var json = new ObjectMapper();
    var body = json.createObjectNode();
    data.accept(body.putArray("data"));
    return new OpenAiCompatibleProviderAdapter(json, request -> body.toString());
  }

  private static OpenAiCompatibleProviderAdapter catalog(String... ids) {
    var json = new ObjectMapper();
    var body = json.createObjectNode();
    var data = body.putArray("data");
    for (String id : ids) {
      data.addObject().put("id", id);
    }
    return new OpenAiCompatibleProviderAdapter(json, request -> body.toString());
  }

  @Test
  void groqListsOnlyTheModelsThePlatformUses() {
    var adapter = catalog(
        "llama-3.3-70b-versatile", "openai/gpt-oss-120b", "whisper-large-v3",
        "qwen/qwen3.8-27b", "openai/gpt-oss-safeguard-20b", "openai/gpt-oss-20b",
        "llama-3.1-8b-instant");

    assertThat(adapter.discoverModels(GROQ))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b");
  }

  @Test
  void groqWithoutTheseModelsListsNothing() {
    var adapter = catalog("gpt-4o", "gpt-4o-mini", "text-embedding-3-small");

    assertThat(adapter.discoverModels(GROQ)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "https://api.openai.com/v1", "https://openrouter.ai/api/v1",
      "https://llm.frc.utn.edu.ar/v1", "https://api.groq.com.evil.example/v1"})
  void otherProvidersKeepTheGenericDiscovery(String baseUrl) {
    var adapter = catalog("gpt-4o-mini", "whisper-1", "openai/gpt-oss-120b", "gpt-4o");

    assertThat(adapter.discoverModels(credentialFor(baseUrl)))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("gpt-4o", "gpt-4o-mini", "openai/gpt-oss-120b");
  }

  @Test
  void groqPublishesTheContextWindowOfEachModelItCertifies() {
    var adapter = catalogWithWindows(data -> {
      data.addObject().put("id", "qwen/qwen3.8-27b").put("context_window", 131_072);
      data.addObject().put("id", "openai/gpt-oss-20b");
    });

    var models = adapter.discoverModels(GROQ);

    assertThat(models).filteredOn(model -> "qwen/qwen3.8-27b".equals(model.modelId()))
        .singleElement()
        .satisfies(model -> assertThat(model.metadata())
            .containsEntry("context_window_tokens", 131_072L));
    assertThat(models).filteredOn(model -> "openai/gpt-oss-20b".equals(model.modelId()))
        .singleElement()
        .satisfies(model -> assertThat(model.metadata()).isEmpty());
  }

  @Test
  void openRouterPublishesTheWindowAsContextLength() {
    var adapter = catalogWithWindows(data ->
        data.addObject().put("id", "anthropic/claude-sonnet-4.5").put("context_length", 32_768));

    assertThat(adapter.discoverModels(credentialFor("https://openrouter.ai/api/v1")))
        .singleElement()
        .satisfies(model -> assertThat(model.metadata())
            .containsEntry("context_window_tokens", 32_768L));
  }

  @Test
  void invalidOrNonPositiveWindowsAreNotCertified() {
    var adapter = catalogWithWindows(data -> {
      data.addObject().put("id", "zero-window").put("context_window", 0);
      data.addObject().put("id", "negative-window").put("context_length", -1);
      data.addObject().put("id", "text-window").put("context_window", "muchos");
    });

    assertThat(adapter.discoverModels(credentialFor("https://openrouter.ai/api/v1")))
        .hasSize(3)
        .allSatisfy(model -> assertThat(model.metadata()).isEmpty());
  }

  @Test
  void theFirstNumericWindowFieldWins() {
    var adapter = catalogWithWindows(data ->
        data.addObject().put("id", "qwen/qwen3.8-27b")
            .put("context_window", 65_536)
            .put("context_length", 131_072));

    assertThat(adapter.discoverModels(GROQ))
        .singleElement()
        .satisfies(model -> assertThat(model.metadata())
            .containsEntry("context_window_tokens", 65_536L));
  }
}
