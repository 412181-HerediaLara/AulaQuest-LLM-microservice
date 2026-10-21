package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Consumo físico de un protocolo en una cohorte; no incluye fondos.
 * @param provider protocolo registrado
 * @param totals filas, tokens conocidos y subtotal de costos conocidos */
public record ProviderConsumption(String provider, ConsumptionTotals totals) { }
