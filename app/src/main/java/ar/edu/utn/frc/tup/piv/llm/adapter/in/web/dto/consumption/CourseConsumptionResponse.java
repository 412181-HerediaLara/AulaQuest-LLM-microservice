package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseConsumptionService;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderConsumption;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import java.util.UUID;

/** Resumen de cohorte sin fondos, saldos financieros ni identidades de alumnos.
 * @param courseCohortId cohorte autorizada
 * @param scope rango y advertencia informativa estimated=true
 * @param volume filas y tokens conocidos
 * @param costUsd subtotal de costos conocidos, no factura completa
 * @param providers consumo de protocolos en esa cohorte */
public record CourseConsumptionResponse(@JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonUnwrapped ConsumptionScope scope, @JsonUnwrapped ConsumptionVolume volume,
    @JsonProperty("cost_usd") String costUsd, List<ProviderItem> providers) {
  /** @param query alcance
   * @param summary cifras agregadas
   * @return DTO con semántica informativa vigente */
  public static CourseConsumptionResponse from(CourseConsumptionQuery query, CourseConsumptionService.Summary summary) {
    var totals = summary.totals();
    return new CourseConsumptionResponse(query.courseCohortId(), ConsumptionScope.of(query.filter()),
        new ConsumptionVolume(totals.calls(), totals.tokensIn(), totals.tokensOut()), ConsumptionFormat.usd(totals.costUsd()),
        summary.providers().stream().map(ProviderItem::from).toList());
  }

  /** @param provider protocolo, no credencial comercial
   * @param volume filas y tokens
   * @param costUsd subtotal conocido; no incluye fondos del proveedor */
  public record ProviderItem(String provider, @JsonUnwrapped ConsumptionVolume volume,
      @JsonProperty("cost_usd") String costUsd) {
    static ProviderItem from(ProviderConsumption item) {
      var totals = item.totals();
      return new ProviderItem(item.provider(), new ConsumptionVolume(totals.calls(), totals.tokensIn(), totals.tokensOut()),
          ConsumptionFormat.usd(totals.costUsd()));
    }
  }
}
