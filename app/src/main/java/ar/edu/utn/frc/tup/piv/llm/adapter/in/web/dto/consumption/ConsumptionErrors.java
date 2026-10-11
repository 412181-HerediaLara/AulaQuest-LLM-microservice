package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Llamadas que no terminaron bien.
 * @param errors cantidad de errores
 * @param errorRatePct porcentaje sobre las llamadas, cadena decimal */
public record ConsumptionErrors(
    long errors, @JsonProperty("error_rate_pct") String errorRatePct) { }
