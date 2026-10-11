package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.List;

/** Detalle de un dominio: sus cifras, su latencia y un item por modelo.
 * @param domain cifras del dominio, en cero si no hubo llamadas
 * @param latency percentiles de latencia
 * @param models consumo por modelo, del que mas cuesta al que menos */
public record DomainDetail(
    DomainConsumption domain,
    LatencyPercentiles latency,
    List<ModelConsumption> models) { }
