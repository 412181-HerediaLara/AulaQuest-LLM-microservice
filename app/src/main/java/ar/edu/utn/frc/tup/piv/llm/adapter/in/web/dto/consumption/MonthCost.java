package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Costo del mes frente al techo, como cadenas decimales.
 * @param costUsd costo del mes hasta el dia medido
 * @param ceilingUsd techo mensual global
 * @param ceilingUsedPct porcentaje del techo ya consumido
 * @param projectedCloseUsd proyeccion lineal del costo al cierre */
public record MonthCost(
    @JsonProperty("cost_usd") String costUsd,
    @JsonProperty("ceiling_usd") String ceilingUsd,
    @JsonProperty("ceiling_used_pct") String ceilingUsedPct,
    @JsonProperty("projected_close_usd") String projectedCloseUsd) { }
