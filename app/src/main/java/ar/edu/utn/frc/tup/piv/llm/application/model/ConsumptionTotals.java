package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

/** Consumo total de un rango y subtotal conocido de costos registrados.
 * @param calls llamadas, exitosas o no
 * @param tokensIn tokens de entrada
 * @param tokensOut tokens de salida
 * @param costUsd subtotal conocido en USD, incluidas estimaciones registradas */
public record ConsumptionTotals(
    long calls, long tokensIn, long tokensOut, BigDecimal costUsd) { }
