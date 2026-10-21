package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GeminiModelDiscoveryTest {
  private static final String CATALOG = """
      {"models": [
        {"name": "models/gemini-3.5-flash-lite", "displayName": "Gemini 3.5 Flash-Lite",
         "supportedGenerationMethods": ["generateContent"]},
        {"name": "models/gemini-2.5-flash-lite", "supportedGenerationMethods": ["generateContent"]},
        {"name": "models/gemini-3.5-flash", "supportedGenerationMethods": ["generateContent"]},
        {"name": "models/gemma-4-31b-it", "supportedGenerationMethods": ["generateContent"]},
        {"name": "models/gemini-embedding-001", "supportedGenerationMethods": ["embedContent"]}
      ]}
      """;

  @Test
  void discoverModels_offersOnlyTheListedModels() {
    var adapter = new GeminiProviderAdapter(new ObjectMapper(), request -> CATALOG);
    var credential = new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-key"));

    assertThat(adapter.discoverModels(credential))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("gemini-3.5-flash-lite");
  }

  @Test
  void isOffered_ignoresThePrefixAndTheCase() {
    assertThat(GeminiModelCatalog.isOffered("models/Gemini-3.5-Flash-Lite ")).isTrue();
    assertThat(GeminiModelCatalog.isOffered("gemini-2.5-flash-lite")).isFalse();
    assertThat(GeminiModelCatalog.isOffered(null)).isFalse();
  }
}
