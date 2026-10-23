package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseConsumptionService;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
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
 * @param breakdown por protocolo y, aparte, las keys personales */
public record CourseConsumptionResponse(@JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonUnwrapped ConsumptionScope scope, @JsonUnwrapped ConsumptionVolume volume,
    @JsonProperty("cost_usd") String costUsd, @JsonUnwrapped Breakdown breakdown) {
  /** @param query alcance
   * @param summary cifras agregadas
   * @return DTO con semántica informativa vigente */
  public static CourseConsumptionResponse from(CourseConsumptionQuery query, CourseConsumptionService.Summary summary) {
    var totals = summary.totals();
    return new CourseConsumptionResponse(query.courseCohortId(), ConsumptionScope.of(query.filter()),
        new ConsumptionVolume(totals.calls(), totals.tokensIn(), totals.tokensOut()), ConsumptionFormat.usd(totals.costUsd()),
        new Breakdown(summary.providers().stream().map(ProviderItem::from).toList(),
            PersonalKeysItem.from(summary.personalKeys())));
  }

  /** @param providers consumo de protocolos en esa cohorte
   * @param personalKeys lo gastado con keys personales de docentes (2026-10-21),
   *     fuera de los totales y de providers */
  public record Breakdown(List<ProviderItem> providers,
      @JsonProperty("personal_keys") PersonalKeysItem personalKeys) { }

  /** Keys personales de docentes, agregadas: sin nombre de key ni docente.
   * @param volume filas y tokens
   * @param costUsd subtotal conocido; lo paga cada docente con su proveedor */
  public record PersonalKeysItem(@JsonUnwrapped ConsumptionVolume volume, @JsonProperty("cost_usd") String costUsd) {
    static PersonalKeysItem from(ConsumptionTotals totals) {
      return new PersonalKeysItem(new ConsumptionVolume(totals.calls(), totals.tokensIn(), totals.tokensOut()),
          ConsumptionFormat.usd(totals.costUsd()));
    }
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
