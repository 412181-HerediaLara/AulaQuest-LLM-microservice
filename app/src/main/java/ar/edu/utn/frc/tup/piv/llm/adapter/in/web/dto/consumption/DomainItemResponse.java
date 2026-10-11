package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** Consumo de un dominio en la lista, sin usuarios ni contenido.
 * @param domain dominio, en snake_case
 * @param measures cifras del dominio, al nivel del item */
public record DomainItemResponse(
    String domain, @JsonUnwrapped ConsumptionMeasures measures) {

  /** @param item consumo del dominio
   * @return el item con los importes ya en formato de cable */
  public static DomainItemResponse from(DomainConsumption item) {
    return new DomainItemResponse(
        item.domain(), ConsumptionMeasures.of(item.totals(), item.errors()));
  }
}
