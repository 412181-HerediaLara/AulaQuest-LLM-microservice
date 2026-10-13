package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import com.fasterxml.jackson.annotation.JsonProperty;

// DTO de frontera HTTP para ProviderCapabilities; componentes en snake_case.
public record ProviderCapabilitiesResponse(
    @JsonProperty("model_discovery") boolean modelDiscovery,
    boolean streaming,
    @JsonProperty("structured_json") boolean structuredJson,
    boolean seed,
    boolean temperature,
    @JsonProperty("top_p") boolean topP,
    @JsonProperty("top_k") boolean topK,
    @JsonProperty("provider_fingerprint") boolean providerFingerprint) {

  /**
   * @param capabilities capacidades del adaptador de proveedor.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static ProviderCapabilitiesResponse from(ProviderCapabilities capabilities) {
    return new ProviderCapabilitiesResponse(
        capabilities.modelDiscovery(),
        capabilities.streaming(),
        capabilities.structuredJson(),
        capabilities.seed(),
        capabilities.temperature(),
        capabilities.topP(),
        capabilities.topK(),
        capabilities.providerFingerprint());
  }
}
