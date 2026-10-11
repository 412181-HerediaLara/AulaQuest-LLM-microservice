package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.YearMonth;

/** Consumo del mes en curso contra el techo mensual.
 * @param month mes calendario, en UTC
 * @param totals llamadas, tokens y costo desde el dia 1 hasta el dia medido
 * @param ceilingUsd techo mensual global en USD
 * @param projectedCloseUsd proyeccion lineal del costo al cierre del mes
 * @param partial si el mes todavia no termino */
public record MonthSummary(
    YearMonth month,
    ConsumptionTotals totals,
    BigDecimal ceilingUsd,
    BigDecimal projectedCloseUsd,
    boolean partial) { }
