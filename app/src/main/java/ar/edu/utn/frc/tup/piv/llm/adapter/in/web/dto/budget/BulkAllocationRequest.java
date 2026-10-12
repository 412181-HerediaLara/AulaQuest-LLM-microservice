package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Cuerpo del docente para asignar el mismo monto a varios alumnos.
 * @param studentIds alumnos que reciben el monto
 * @param allocatedUsd monto total asignado a cada uno, cadena decimal
 * @param reason motivo opcional */
public record BulkAllocationRequest(
    @JsonProperty("student_ids") List<String> studentIds,
    @JsonProperty("allocated_usd") String allocatedUsd,
    String reason) { }
