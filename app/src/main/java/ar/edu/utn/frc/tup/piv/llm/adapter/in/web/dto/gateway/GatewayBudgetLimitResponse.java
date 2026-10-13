package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import java.math.BigDecimal;

// DTO de frontera HTTP para GatewayBudget.Limit; componentes en snake_case.
public record GatewayBudgetLimitResponse(
    @JsonProperty("max_calls") int maxCalls,
    @JsonProperty("max_cost_usd") @JsonSerialize(using = PlainDecimalSerializer.class) BigDecimal maxCostUsd) {

  /**
   * @param limit límite diario configurado para una función.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static GatewayBudgetLimitResponse from(GatewayBudget.Limit limit) {
    return new GatewayBudgetLimitResponse(limit.maxCalls(), limit.maxCostUsd());
  }
}
