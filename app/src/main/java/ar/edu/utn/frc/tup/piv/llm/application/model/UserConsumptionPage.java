package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.List;

/** Una pagina de consumo por usuario y el total de filas de la consulta.
 * @param items filas de la pagina, de mayor a menor consumo
 * @param totalItems total de filas que cumplen la consulta */
public record UserConsumptionPage(List<UserConsumption> items, long totalItems) { }
