package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Percentiles de latencia de las llamadas de un dominio, en milisegundos.
 * @param p50Ms mediana
 * @param p95Ms percentil 95 */
public record LatencyPercentiles(long p50Ms, long p95Ms) { }
