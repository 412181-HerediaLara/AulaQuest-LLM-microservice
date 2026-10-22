package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GeminiProviderAdapterDiscoveryTest {
  private static final ProviderCredentialMaterial CREDENTIAL =
      new ProviderCredentialMaterial("gemini", Map.of(), Map.of("apiKey", "synthetic-key"));
  /** Único modelo que el descubrimiento de este adapter ofrece hoy. */
  private static final String OFFERED_MODEL = "gemini-3.5-flash-lite";

  private static GeminiProviderAdapter adapterWith(String models) {
    var json = new ObjectMapper();
    return new GeminiProviderAdapter(json, request -> models);
  }

  private static String catalogWith(String inputTokenLimit) {
    return "{\"models\":[{\"name\":\"models/" + OFFERED_MODEL + "\",\"displayName\":\"Gemini\","
        + "\"version\":\"v1\"," + inputTokenLimit
        + "\"supportedGenerationMethods\":[\"generateContent\"]}]}";
  }

  @Test
  void publishesTheInputTokenLimitAsContextWindow() {
    var adapter = adapterWith(catalogWith("\"inputTokenLimit\":1048576,"));

    assertThat(adapter.discoverModels(CREDENTIAL))
        .singleElement()
        .satisfies(model -> {
          assertThat(model.modelId()).isEqualTo(OFFERED_MODEL);
          assertThat(model.metadata())
              .containsEntry("context_window_tokens", 1_048_576L)
              .containsEntry("generation_method", "generateContent");
        });
  }

  @Test
  void keepsTheGenerationMethodWithoutInventingAWindow() {
    var adapter = adapterWith(catalogWith(""));

    assertThat(adapter.discoverModels(CREDENTIAL))
        .singleElement()
        .satisfies(model -> assertThat(model.metadata())
            .containsEntry("generation_method", "generateContent")
            .doesNotContainKey("context_window_tokens"));
  }

  @Test
  void ignoresNonPositiveOrTextualLimits() {
    var zero = adapterWith(catalogWith("\"inputTokenLimit\":0,"));
    var textual = adapterWith(catalogWith("\"inputTokenLimit\":\"many\","));

    assertThat(zero.discoverModels(CREDENTIAL)).singleElement()
        .satisfies(model -> assertThat(model.metadata()).doesNotContainKey("context_window_tokens"));
    assertThat(textual.discoverModels(CREDENTIAL)).singleElement()
        .satisfies(model -> assertThat(model.metadata()).doesNotContainKey("context_window_tokens"));
  }
}
