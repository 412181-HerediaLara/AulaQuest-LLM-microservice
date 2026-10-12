package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Cuerpo del docente para asignar dinero a un alumno.
 * @param allocatedUsd monto total asignado, cadena decimal
 * @param reason motivo opcional */
public record AllocationRequest(
    @JsonProperty("allocated_usd") String allocatedUsd, String reason) { }
