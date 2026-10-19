package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleProviderAdapterDiscoveryTest {
  private static final ProviderCredentialMaterial GROQ = new ProviderCredentialMaterial(
      "openai-compatible",
      Map.of("baseUrl", "https://api.groq.com/openai/v1"),
      Map.of("apiKey", "synthetic-key"));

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
  void listsOnlyTheModelsThePlatformUses() {
    var adapter = catalog(
        "llama-3.3-70b-versatile", "openai/gpt-oss-120b", "whisper-large-v3",
        "qwen/qwen3.8-27b", "openai/gpt-oss-safeguard-20b", "openai/gpt-oss-20b",
        "llama-3.1-8b-instant");

    assertThat(adapter.discoverModels(GROQ))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b");
  }

  @Test
  void aProviderWithoutTheseModelsListsNothing() {
    var adapter = catalog("gpt-4o", "gpt-4o-mini", "text-embedding-3-small");

    assertThat(adapter.discoverModels(GROQ)).isEmpty();
  }
}
