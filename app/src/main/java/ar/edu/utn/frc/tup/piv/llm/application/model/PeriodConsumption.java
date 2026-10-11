package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.LocalDate;

/** Consumo de un periodo que tuvo llamadas.
 * @param periodStart primer dia del periodo, en UTC
 * @param totals llamadas, tokens y costo del periodo */
public record PeriodConsumption(LocalDate periodStart, ConsumptionTotals totals) { }
