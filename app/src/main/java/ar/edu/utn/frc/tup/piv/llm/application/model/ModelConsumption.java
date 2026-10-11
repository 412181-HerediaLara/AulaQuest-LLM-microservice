package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Consumo de un modelo dentro de un dominio. Sin usuarios ni contenido.
 * @param provider proveedor del modelo
 * @param model modelo usado
 * @param totals llamadas, tokens y costo del modelo
 * @param errors llamadas que no terminaron bien
 * @param avgLatencyMs latencia media de las llamadas */
public record ModelConsumption(
    String provider,
    String model,
    ConsumptionTotals totals,
    long errors,
    double avgLatencyMs) { }
