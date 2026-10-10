package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

/** Consumo total de un rango. El costo es exacto, con 8 decimales.
 * @param calls llamadas, exitosas o no
 * @param tokensIn tokens de entrada
 * @param tokensOut tokens de salida
 * @param costUsd costo estimado en USD */
public record ConsumptionTotals(
    long calls, long tokensIn, long tokensOut, BigDecimal costUsd) { }
