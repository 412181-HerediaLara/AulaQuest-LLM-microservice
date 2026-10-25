package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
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
  void groqListsOnlyTheModelsThePlatformUsesPlusTheSafeguard() {
    var adapter = catalog(
        "llama-3.3-70b-versatile", "openai/gpt-oss-120b", "whisper-large-v3",
        "qwen/qwen3.8-27b", "openai/gpt-oss-safeguard-20b", "openai/gpt-oss-20b",
        "llama-3.1-8b-instant", "meta-llama/llama-guard-4-12b");

    assertThat(adapter.discoverModels(GROQ))
        .extracting(ModelDescriptor::modelId)
        .containsExactly(
            "openai/gpt-oss-120b", "openai/gpt-oss-20b", "openai/gpt-oss-safeguard-20b", "qwen/qwen3.8-27b");
  }

  @Test
  void openAiOffersOnlyOmniModeration() {
    var adapter = catalog("gpt-4o-mini", "omni-moderation-latest", "omni-moderation-2024-09-26",
        "text-moderation-latest", "text-embedding-3-small");

    assertThat(adapter.discoverModels(credentialFor("https://api.openai.com/v1")))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("omni-moderation-latest");
  }

  @Test
  void theOpenAiKeyRegistersNeitherChatNorEmbeddings() {
    var adapter = catalog();
    var openAi = Map.of("baseUrl", "https://api.openai.com/v1");

    assertThat(adapter.isRegistrable(openAi, "gpt-4o-mini")).isFalse();
    assertThat(adapter.isRegistrable(openAi, "omni-moderation-latest")).isTrue();
    assertThat(adapter.registersEmbeddings(openAi)).isFalse();
    assertThat(adapter.registersEmbeddings(Map.of("baseUrl", "https://api.groq.com/openai/v1"))).isTrue();
  }

  @Test
  void aFixedListThatOnlyMatchesTheSafeguardIsStillLogged(CapturedOutput output) {
    var adapter = catalog("llama-3.3-70b-versatile", "openai/gpt-oss-safeguard-20b");

    assertThat(adapter.discoverModels(GROQ))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("openai/gpt-oss-safeguard-20b");
    assertThat(output).contains("Descubrimiento sin modelos en api.groq.com: publica 1 de chat");
  }

  @Test
  void groqWithoutTheseModelsListsNothing() {
    var adapter = catalog("gpt-4o", "gpt-4o-mini", "text-embedding-3-small");

    assertThat(adapter.discoverModels(GROQ)).isEmpty();
  }

  @Test
  void openRouterListsOnlyTheChosenPaidModels() {
    var adapter = catalog(
        "z-ai/glm-4.5", "openai/gpt-oss-120b", "openai/gpt-oss-120b:free",
        "meta-llama/llama-3.3-70b-instruct", "meta-llama/llama-3.3-70b-instruct:free",
        "qwen/qwen3.8-27b", "z-ai/glm-5.3-flash:batch", "openai/gpt-oss-20b",
        "openai/text-embedding-3-small");

    assertThat(adapter.discoverModels(credentialFor("https://openrouter.ai/api/v1")))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b", "typesafe/jev-1.13");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "https://api.openai.com.evil.example/v1", "https://openrouter.ai.evil.example/api/v1",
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
        data.addObject().put("id", "openai/gpt-oss-120b").put("context_length", 32_768));

    assertThat(adapter.discoverModels(credentialFor("https://openrouter.ai/api/v1")))
        .filteredOn(model -> "openai/gpt-oss-120b".equals(model.modelId()))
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

    assertThat(adapter.discoverModels(credentialFor("https://llm.frc.utn.edu.ar/v1")))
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

  @Test
  void aFixedListThatMatchesNothingIsLogged(CapturedOutput output) {
    var adapter = catalog("openai/gpt-oss-120b-renamed", "z-ai/glm-4.5");

    assertThat(adapter.discoverModels(credentialFor("https://openrouter.ai/api/v1")))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("typesafe/jev-1.13");
    assertThat(output).contains("Descubrimiento sin modelos en openrouter.ai: publica 2 de chat");
    assertThat(output).doesNotContain("synthetic-key");
  }

  @Test
  void anEmptyCatalogAnOpenHostOrTheModerationOnlyOpenAiIsNotLogged(CapturedOutput output) {
    assertThat(catalog().discoverModels(GROQ)).isEmpty();
    assertThat(catalog("gpt-4o").discoverModels(credentialFor("https://llm.frc.utn.edu.ar/v1"))).hasSize(1);
    assertThat(catalog("gpt-4o", "omni-moderation-latest")
        .discoverModels(credentialFor("https://api.openai.com/v1"))).hasSize(1);
    assertThat(catalog("openai/gpt-oss-20b").discoverModels(GROQ)).hasSize(1);

    assertThat(output).doesNotContain("Descubrimiento sin modelos");
  }
}
