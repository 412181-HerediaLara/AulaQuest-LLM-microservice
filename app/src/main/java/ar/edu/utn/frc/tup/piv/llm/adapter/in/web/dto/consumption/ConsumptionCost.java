package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Costo estimado, como cadenas decimales en USD.
 * @param costUsd costo total
 * @param avgCostPerCallUsd costo medio por llamada */
public record ConsumptionCost(
    @JsonProperty("cost_usd") String costUsd,
    @JsonProperty("avg_cost_per_call_usd") String avgCostPerCallUsd) { }
