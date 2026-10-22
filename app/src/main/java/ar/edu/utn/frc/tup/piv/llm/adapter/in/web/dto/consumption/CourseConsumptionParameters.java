package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import org.springframework.web.bind.annotation.BindParam;

/** Filtros opcionales recibidos antes de validar el alcance autorizado.
 * @param from primer día UTC
 * @param to último día UTC
 * @param includeNonAi inclusión de snapshots false
 * @param provider protocolo opcional
 * @param domain dominio opcional */
public record CourseConsumptionParameters(String from, String to,
    @BindParam("include_non_ai") String includeNonAi, String provider, String domain) { }
