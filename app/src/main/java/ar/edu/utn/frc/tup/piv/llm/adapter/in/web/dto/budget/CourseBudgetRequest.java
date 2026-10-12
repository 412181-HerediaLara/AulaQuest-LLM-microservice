package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Cuerpo del ADMIN para fijar el total de un curso.
 * @param totalUsd total en USD, cadena decimal con hasta 4 decimales
 * @param reason motivo, obligatorio */
public record CourseBudgetRequest(
    @JsonProperty("total_usd") String totalUsd, String reason) { }
