package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.LocalDate;

/** Punto de la evolucion: un periodo completo, con o sin consumo.
 * @param periodStart primer dia del periodo
 * @param periodEnd ultimo dia del periodo, incluido
 * @param totals llamadas, tokens y costo; en cero si no hubo consumo
 * @param partial si el periodo todavia no termino */
public record ConsumptionPoint(
    LocalDate periodStart,
    LocalDate periodEnd,
    ConsumptionTotals totals,
    boolean partial) { }
