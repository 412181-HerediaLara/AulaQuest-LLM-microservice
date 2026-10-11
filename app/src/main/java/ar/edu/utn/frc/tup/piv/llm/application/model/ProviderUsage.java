package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

/** Consumo acumulado de un proveedor que tuvo llamadas.
 * @param provider proveedor, en minusculas
 * @param costUsd costo estimado acumulado, exacto */
public record ProviderUsage(String provider, BigDecimal costUsd) { }
