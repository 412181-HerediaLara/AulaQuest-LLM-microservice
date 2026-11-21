package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.KnownProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.OrganizationProvider;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** Contrato de los proveedores BYOK del catálogo de la organización. */
public final class ByokProviderDtos {
  private ByokProviderDtos() { }

  /** @param known lista fija
   * @param providers proveedores vigentes con sus modelos
   * @return la respuesta del listado */
  static ProvidersResponse listing(List<KnownProvider> known, List<OrganizationProvider> providers) {
    return new ProvidersResponse(known.stream().map(KnownItem::from).toList(),
        providers.stream().map(ProviderItem::from).toList());
  }

  /** Alta: {@code known_id}, o bien {@code label} y {@code base_url}.
   * @param knownId id de la lista fija
   * @param label nombre de "otro proveedor"
   * @param baseUrl URL de "otro proveedor" */
  public record CreateProviderRequest(@JsonProperty("known_id") String knownId, String label,
      @JsonProperty("base_url") String baseUrl) { }

  /** @param knownId id de la lista fija
   * @param label nombre para mostrar
   * @param baseUrl URL base */
  public record KnownItem(@JsonProperty("known_id") String knownId, String label,
      @JsonProperty("base_url") String baseUrl) {
    static KnownItem from(KnownProvider known) {
      return new KnownItem(known.id(), known.label(), known.baseUrl());
    }
  }

  // Un proveedor de la organización; models es null donde no se cuenta (alta).
  public record ProviderItem(UUID id, String provider, String label, @JsonProperty("base_url") String baseUrl,
      @JsonProperty("known_id") String knownId, Integer models) {
    static ProviderItem from(OrganizationProvider entry) {
      var found = entry.provider();
      return new ProviderItem(found.id(), found.provider(), found.label(), found.baseUrl(), found.knownId(),
          entry.models());
    }
  }

  /** @param known lista fija
   * @param providers proveedores vigentes de la organización */
  public record ProvidersResponse(List<KnownItem> known, List<ProviderItem> providers) { }
}
