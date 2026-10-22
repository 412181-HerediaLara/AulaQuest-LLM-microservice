package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GeminiProviderAdapterDiscoveryTest {
  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-key"));

  private static GeminiProviderAdapter adapterWith(String models) {
    var json = new ObjectMapper();
    return new GeminiProviderAdapter(json, request -> models);
  }

  @Test
  void publishesTheInputTokenLimitAsContextWindow() {
    var adapter = adapterWith("""
        {"models":[{"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash",
        "version":"v1","inputTokenLimit":1048576,
        "supportedGenerationMethods":["generateContent"]}]}
        """);

    assertThat(adapter.discoverModels(CREDENTIAL))
        .singleElement()
        .satisfies(model -> {
          assertThat(model.modelId()).isEqualTo("gemini-2.5-flash");
          assertThat(model.metadata())
              .containsEntry("context_window_tokens", 1_048_576L)
              .containsEntry("generation_method", "generateContent");
        });
  }

  @Test
  void keepsTheGenerationMethodWithoutInventingAWindow() {
    var adapter = adapterWith("""
        {"models":[{"name":"models/gemini-legacy","version":"v1",
        "supportedGenerationMethods":["generateContent"]}]}
        """);

    assertThat(adapter.discoverModels(CREDENTIAL))
        .singleElement()
        .satisfies(model -> assertThat(model.metadata())
            .containsEntry("generation_method", "generateContent")
            .doesNotContainKey("context_window_tokens"));
  }

  @Test
  void ignoresNonPositiveOrTextualLimits() {
    var adapter = adapterWith("""
        {"models":[
        {"name":"models/zero-limit","inputTokenLimit":0,
        "supportedGenerationMethods":["generateContent"]},
        {"name":"models/text-limit","inputTokenLimit":"many",
        "supportedGenerationMethods":["generateContent"]}]}
        """);

    assertThat(adapter.discoverModels(CREDENTIAL))
        .hasSize(2)
        .allSatisfy(model -> assertThat(model.metadata())
            .doesNotContainKey("context_window_tokens"));
  }
}
