package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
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

  @Test
  void openRouterListsOnlyTheChosenPaidModels() {
    var adapter = catalog(
        "z-ai/glm-4.5", "openai/gpt-oss-120b", "openai/gpt-oss-120b:free",
        "meta-llama/llama-3.3-70b-instruct", "meta-llama/llama-3.3-70b-instruct:free",
        "qwen/qwen3.8-27b", "z-ai/glm-5.3-flash:batch", "openai/gpt-oss-20b",
        "openai/text-embedding-3-small");

    assertThat(adapter.discoverModels(credentialFor("https://openrouter.ai/api/v1")))
        .extracting(ModelDescriptor::modelId)
        .containsExactly(
            "meta-llama/llama-3.3-70b-instruct", "openai/gpt-oss-120b", "openai/gpt-oss-20b",
            "qwen/qwen3.8-27b");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "https://api.openai.com/v1", "https://openrouter.ai.evil.example/api/v1",
      "https://llm.frc.utn.edu.ar/v1", "https://api.groq.com.evil.example/v1"})
  void otherProvidersKeepTheGenericDiscovery(String baseUrl) {
    var adapter = catalog("gpt-4o-mini", "whisper-1", "openai/gpt-oss-120b", "gpt-4o");

    assertThat(adapter.discoverModels(credentialFor(baseUrl)))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("gpt-4o", "gpt-4o-mini", "openai/gpt-oss-120b");
  }
}
