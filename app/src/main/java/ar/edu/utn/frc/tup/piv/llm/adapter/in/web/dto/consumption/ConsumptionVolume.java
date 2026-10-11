package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Volumen de llamadas y tokens.
 * @param calls llamadas, exitosas o no
 * @param tokensIn tokens de entrada
 * @param tokensOut tokens de salida */
public record ConsumptionVolume(
    long calls,
    @JsonProperty("tokens_in") long tokensIn,
    @JsonProperty("tokens_out") long tokensOut) { }
