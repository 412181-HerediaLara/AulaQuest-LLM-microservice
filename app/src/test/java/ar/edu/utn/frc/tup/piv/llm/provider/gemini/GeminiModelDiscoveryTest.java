package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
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

  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-key"));

  @Test
  void discoverModels_offersOnlyTheListedModels(CapturedOutput output) {
    var adapter = new GeminiProviderAdapter(new ObjectMapper(), request -> CATALOG);

    assertThat(adapter.discoverModels(CREDENTIAL))
        .extracting(ModelDescriptor::modelId)
        .containsExactly("gemini-3.5-flash-lite");
    assertThat(output).doesNotContain("Descubrimiento sin modelos");
  }

  @Test
  void discoverModels_logsWhenTheListedModelIsGone(CapturedOutput output) {
    var catalog = "{\"models\": [{\"name\": \"models/gemini-3.5-flash\","
        + " \"supportedGenerationMethods\": [\"generateContent\"]}]}";
    var adapter = new GeminiProviderAdapter(new ObjectMapper(), request -> catalog);

    assertThat(adapter.discoverModels(CREDENTIAL)).isEmpty();
    assertThat(output).contains("Descubrimiento sin modelos en Gemini: publica 1 de texto");
    assertThat(output).doesNotContain("synthetic-key");
  }

  @Test
  void isOffered_ignoresThePrefixAndTheCase() {
    assertThat(GeminiModelCatalog.isOffered("models/Gemini-3.5-Flash-Lite ")).isTrue();
    assertThat(GeminiModelCatalog.isOffered("gemini-2.5-flash-lite")).isFalse();
    assertThat(GeminiModelCatalog.isOffered(null)).isFalse();
  }

  @Test
  void isRegistrable_followsTheOfferedList() {
    var adapter = new GeminiProviderAdapter(new ObjectMapper(), request -> CATALOG);

    assertThat(adapter.isRegistrable(Map.of(), "gemini-3.5-flash-lite")).isTrue();
    assertThat(adapter.isRegistrable(Map.of(), "gemini-3.5-flash")).isFalse();
  }
}
