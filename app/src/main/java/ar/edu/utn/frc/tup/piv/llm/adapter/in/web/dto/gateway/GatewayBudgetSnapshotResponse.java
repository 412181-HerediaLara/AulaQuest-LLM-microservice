package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import java.math.BigDecimal;
import java.time.LocalDate;

// DTO de frontera HTTP para GatewayBudget.Snapshot; componentes en snake_case.
public record GatewayBudgetSnapshotResponse(
    ModelFunction function,
    LocalDate period,
    int calls,
    @JsonProperty("cost_usd") @JsonSerialize(using = PlainDecimalSerializer.class) BigDecimal costUsd,
    GatewayBudgetLimitResponse limit) {

  /**
   * @param snapshot estado de presupuesto de una función.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static GatewayBudgetSnapshotResponse from(GatewayBudget.Snapshot snapshot) {
    return new GatewayBudgetSnapshotResponse(
        snapshot.function(),
        snapshot.period(),
        snapshot.calls(),
        snapshot.costUsd(),
        GatewayBudgetLimitResponse.from(snapshot.limit()));
  }
}
