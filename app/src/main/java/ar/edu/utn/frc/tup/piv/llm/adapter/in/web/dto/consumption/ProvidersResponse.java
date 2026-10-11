package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderBalance;
import java.util.List;

/** Saldo de cada proveedor con uso. No depende de un rango de fechas.
 * @param estimated siempre verdadero: el costo es una estimacion
 * @param items un item por proveedor */
public record ProvidersResponse(boolean estimated, List<ProviderItemResponse> items) {

  /** @param providers saldos de los proveedores con uso
   * @return la respuesta de cable */
  public static ProvidersResponse of(List<ProviderBalance> providers) {
    return new ProvidersResponse(
        true, providers.stream().map(ProviderItemResponse::from).toList());
  }
}
