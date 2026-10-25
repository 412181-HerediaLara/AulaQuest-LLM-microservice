package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import org.springframework.web.bind.annotation.BindParam;

/** Filtros y página recibidos antes de validar.
 * @param from primer día UTC
 * @param to último día UTC
 * @param includeNonAi inclusión de cursos sin IA
 * @param page página, desde cero
 * @param size filas por página, hasta 100 */
public record CourseStudentUsageParameters(String from, String to,
    @BindParam("include_non_ai") String includeNonAi, String page, String size) { }
