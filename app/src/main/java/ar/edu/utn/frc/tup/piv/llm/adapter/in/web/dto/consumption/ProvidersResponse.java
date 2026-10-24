package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.service.AiProviderFundsService.ProviderSpend;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import java.util.List;

/** Saldo de cada proveedor con uso y lo que gastaron sus keys en el período;
 * el saldo no depende del período.
 * @param estimated siempre verdadero: el costo es una estimacion
 * @param period período del gasto
 * @param items un item por proveedor */
public record ProvidersResponse(boolean estimated, ConsumptionPeriodResponse period,
    List<ProviderSpendItem> items) {

  /** @param filter período del gasto
   * @param providers saldo y gasto de los proveedores con uso
   * @return la respuesta de cable */
  public static ProvidersResponse of(ConsumptionFilter filter, List<ProviderSpend> providers) {
    return new ProvidersResponse(true, ConsumptionPeriodResponse.of(filter),
        providers.stream().map(ProviderSpendItem::from).toList());
  }
}
