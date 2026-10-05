package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

// DTO de frontera HTTP para ModelDescriptor; componentes en snake_case.
public record ModelDescriptorResponse(
    @JsonProperty("model_id") String modelId,
    @JsonProperty("display_name") String displayName,
    String revision,
    ProviderCapabilitiesResponse capabilities,
    Map<String, Object> metadata) {

  /**
   * @param descriptor modelo descubierto en el proveedor.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static ModelDescriptorResponse from(ModelDescriptor descriptor) {
    return new ModelDescriptorResponse(
        descriptor.modelId(),
        descriptor.displayName(),
        descriptor.revision(),
        ProviderCapabilitiesResponse.from(descriptor.capabilities()),
        descriptor.metadata());
  }
}
