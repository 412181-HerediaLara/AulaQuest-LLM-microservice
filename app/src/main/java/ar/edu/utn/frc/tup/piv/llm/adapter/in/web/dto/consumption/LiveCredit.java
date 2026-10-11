package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/** Credito consultado en vivo al proveedor; hoy ningun proveedor lo ofrece.
 * @param remainingUsd credito restante segun el proveedor
 * @param checkedAt instante de la consulta, en UTC */
public record LiveCredit(
    @JsonProperty("remaining_usd") String remainingUsd,
    @JsonProperty("checked_at") Instant checkedAt) { }
