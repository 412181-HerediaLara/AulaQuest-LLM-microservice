package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

/** Dinero asignado, consumido y restante de un usuario, en USD.
 * @param allocatedUsd total asignado; cero para un profesor
 * @param consumedUsd costo estimado consumido
 * @param remainingUsd asignado menos consumido; cero para un profesor */
public record UserAmounts(
    @JsonProperty("allocated_usd") String allocatedUsd,
    @JsonProperty("consumed_usd") String consumedUsd,
    @JsonProperty("remaining_usd") String remainingUsd) {

  /** @param item consumo exacto del usuario
   * @param professor si es profesor, que no recibe dinero asignado
   * @return los importes en formato de cable */
  public static UserAmounts of(UserConsumption item, boolean professor) {
    return new UserAmounts(
        ConsumptionFormat.usd(professor ? BigDecimal.ZERO : item.allocatedUsd()),
        ConsumptionFormat.usd(item.consumedUsd()),
        ConsumptionFormat.usd(item.remainingUsd(professor)));
  }
}
