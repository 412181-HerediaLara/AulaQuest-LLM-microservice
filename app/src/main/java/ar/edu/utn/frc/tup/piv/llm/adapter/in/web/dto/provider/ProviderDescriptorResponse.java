package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// DTO de frontera HTTP para ProviderDescriptor; componentes en snake_case.
public record ProviderDescriptorResponse(
    String key,
    @JsonProperty("display_name") String displayName,
    @JsonProperty("adapter_version") String adapterVersion,
    @JsonProperty("credential_fields") List<CredentialFieldResponse> credentialFields,
    ProviderCapabilitiesResponse capabilities) {

  /**
   * @param descriptor descriptor del adaptador instalado.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static ProviderDescriptorResponse from(ProviderDescriptor descriptor) {
    return new ProviderDescriptorResponse(
        descriptor.key(),
        descriptor.displayName(),
        descriptor.adapterVersion(),
        descriptor.credentialFields().stream().map(CredentialFieldResponse::from).toList(),
        ProviderCapabilitiesResponse.from(descriptor.capabilities()));
  }
}
