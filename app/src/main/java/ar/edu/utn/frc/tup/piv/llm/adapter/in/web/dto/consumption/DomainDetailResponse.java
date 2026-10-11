package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.DomainDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.ModelConsumption;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Detalle de un dominio: cifras, latencia y un item por modelo.
 * @param domain dominio, en snake_case
 * @param scope periodo, cursos sin IA y rotulo de estimado
 * @param measures cifras del dominio, al nivel de la respuesta
 * @param latencyMs mediana y percentil 95 de la latencia
 * @param models un item por modelo */
public record DomainDetailResponse(
    String domain,
    @JsonUnwrapped ConsumptionScope scope,
    @JsonUnwrapped ConsumptionMeasures measures,
    @JsonProperty("latency_ms") Latency latencyMs,
    List<Model> models) {

  /** Latencia de las llamadas del dominio.
   * @param p50 mediana, en milisegundos
   * @param p95 percentil 95, en milisegundos */
  public record Latency(long p50, long p95) { }

  // Consumo de un modelo dentro del dominio.
  /** @param providerKey proveedor del modelo
   * @param model modelo usado
   * @param volume llamadas y tokens, al nivel del item
   * @param costUsd costo estimado, cadena decimal
   * @param errors llamadas que no terminaron bien */
  public record Model(
      @JsonProperty("provider_key") String providerKey,
      String model,
      @JsonUnwrapped ConsumptionVolume volume,
      @JsonProperty("cost_usd") String costUsd,
      long errors) {

    static Model from(ModelConsumption item) {
      var totals = item.totals();
      return new Model(
          item.provider(),
          item.model(),
          new ConsumptionVolume(totals.calls(), totals.tokensIn(), totals.tokensOut()),
          ConsumptionFormat.usd(totals.costUsd()),
          item.errors());
    }
  }

  /** @param filter filtro con el que se consulto
   * @param detail detalle del dominio
   * @return la respuesta de cable */
  public static DomainDetailResponse of(
      ConsumptionFilter filter, DomainDetail detail) {
    var summary = detail.domain();
    return new DomainDetailResponse(
        summary.domain(),
        ConsumptionScope.of(filter),
        ConsumptionMeasures.of(summary.totals(), summary.errors()),
        new Latency(detail.latency().p50Ms(), detail.latency().p95Ms()),
        detail.models().stream().map(Model::from).toList());
  }
}
