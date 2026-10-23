package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/** Consulta si existe un adaptador instalado para una clave de proveedor. */
public interface ProviderAvailabilityPort {
  /** @param providerKey clave del proveedor.
   * @return {@code true} si el adaptador está instalado y la clave es válida. */
  boolean isInstalled(String providerKey);

  /** @param providerKey adaptador instalado
   * @param modelId modelo efectivo
   * @return si el motor certifica cómputo en proceso sin costo externo */
  default boolean isNonBillableLocalModel(String providerKey, String modelId) {
    return false;
  }
}
