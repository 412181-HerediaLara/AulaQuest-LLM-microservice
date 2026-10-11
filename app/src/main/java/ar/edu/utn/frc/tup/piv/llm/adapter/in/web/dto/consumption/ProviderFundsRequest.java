package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Cuerpo de la carga de fondos de un proveedor.
 * @param amountUsd total aportado vigente, cadena decimal con hasta 4 decimales
 * @param reason motivo de la carga */
public record ProviderFundsRequest(
    @JsonProperty("amount_usd") String amountUsd, String reason) { }
