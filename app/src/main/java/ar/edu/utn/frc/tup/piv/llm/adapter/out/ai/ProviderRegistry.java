package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Selector Registry/Strategy. Una clave duplicada es un error de deployment,
 * nunca una elección arbitraria. */
@Component
public class ProviderRegistry implements ProviderAvailabilityPort, ProviderCatalogPort {
  /** Adaptadores de proveedor instalados, indexados por clave normalizada. */
  private final Map<String, AiProviderAdapter> adapters;

  /** Con el control de direcciones de producción: no admite direcciones internas.
   * @param candidates adaptadores de proveedor descubiertos por Spring.
   * @throws IllegalStateException si dos adaptadores declaran la misma */
  public ProviderRegistry(List<AiProviderAdapter> candidates) {
    this(candidates, ProviderEndpointGuard.strict());
  }

  /** Cada adapter queda envuelto con el control de direcciones (HU 10087).
   * @param candidates adaptadores de proveedor descubiertos por Spring.
   * @param guard control de URLs de proveedor que apuntan a la red interna.
   * @throws IllegalStateException si dos adaptadores declaran la misma */
  @org.springframework.beans.factory.annotation.Autowired
  public ProviderRegistry(List<AiProviderAdapter> candidates, ProviderEndpointGuard guard) {
    var resolved = new LinkedHashMap<String, AiProviderAdapter>();
    List<AiProviderAdapter> guarded = candidates.stream()
        .<AiProviderAdapter>map(candidate -> new EndpointGuardedProviderAdapter(candidate, guard))
        .toList();
    for (var candidate : guarded) {
      String key = normalize(candidate.descriptor().key());
      if (resolved.putIfAbsent(key, candidate) != null) {
        throw new IllegalStateException("Hay más de un adaptador registrado para " + key);
      }
    }
    adapters = Map.copyOf(resolved);
  }

  /** Obtiene el adaptador instalado para una clave de proveedor.
   * @param providerKey clave del proveedor.
   * @return el adaptador instalado.
   * @throws ProviderException si la clave es inválida o no hay */
  @Override
  public AiProviderAdapter required(String providerKey) {
    var adapter = adapters.get(normalize(providerKey));
    if (adapter == null) {
      throw new ProviderException(
          "PROVIDER_NOT_INSTALLED", "El proveedor no está instalado: " + providerKey);
    }
    return adapter;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isInstalled(String providerKey) {
    try {
      required(providerKey);
      return true;
    } catch (ProviderException exception) {
      return false;
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean isNonBillableLocalModel(String providerKey, String modelId) {
    return isInstalled(providerKey) && required(providerKey).isNonBillableLocalModel(modelId);
  }

  /** Lista los descriptores de todos los adaptadores instalados, ordenados por
   * clave.
   * @return los descriptores instalados. */
  @Override
  public List<ProviderDescriptor> descriptors() {
    return adapters.values().stream()
        .map(AiProviderAdapter::descriptor)
        .sorted(java.util.Comparator.comparing(ProviderDescriptor::key))
        .toList();
  }

  /** Normaliza y valida una clave de proveedor.
   * @param key clave cruda a normalizar.
   * @return la clave en minúsculas.
   * @throws ProviderException si la clave no matchea el formato */
  private String normalize(String key) {
    if (key == null || !key.matches("[a-z][a-z0-9-]{1,63}")) {
      throw new ProviderException("INVALID_PROVIDER", "providerKey inválido");
    }
    return key.toLowerCase(Locale.ROOT);
  }
}
