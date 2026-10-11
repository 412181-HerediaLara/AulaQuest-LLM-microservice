package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Consumo por dominio, del que mas cuesta al que menos.
 * @param scope periodo, cursos sin IA y rotulo de estimado
 * @param items un item por dominio */
public record DomainsResponse(
    @JsonUnwrapped ConsumptionScope scope, List<DomainItemResponse> items) {

  /** @param filter filtro con el que se consulto
   * @param domains consumo por dominio
   * @return la respuesta de cable */
  public static DomainsResponse of(
      ConsumptionFilter filter, List<DomainConsumption> domains) {
    return new DomainsResponse(
        ConsumptionScope.of(filter),
        domains.stream().map(DomainItemResponse::from).toList());
  }
}
