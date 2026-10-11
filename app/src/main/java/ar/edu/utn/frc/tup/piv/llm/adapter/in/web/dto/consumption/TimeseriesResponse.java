package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionPoint;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

/** Evolucion del consumo por dia, semana o mes.
 * @param granularity day, week o month
 * @param timezone siempre UTC
 * @param domain dominio al que se acoto; nulo para el total
 * @param scope periodo, cursos sin IA y rotulo de estimado
 * @param points un punto por periodo, del mas antiguo al mas nuevo */
public record TimeseriesResponse(
    String granularity,
    String timezone,
    @JsonInclude(JsonInclude.Include.ALWAYS) String domain,
    @JsonUnwrapped ConsumptionScope scope,
    List<TimeseriesPointResponse> points) {

  /** Zona horaria de todos los periodos. */
  private static final String UTC = "UTC";

  /** @param query consulta con la que se armo la serie
   * @param points puntos de la serie, sin huecos
   * @return la respuesta de cable */
  public static TimeseriesResponse of(
      TimeseriesQuery query, List<ConsumptionPoint> points) {
    return new TimeseriesResponse(
        query.granularity().wire(),
        UTC,
        query.domain() == null ? null : query.domain().wire(),
        ConsumptionScope.of(query.filter()),
        points.stream().map(TimeseriesPointResponse::from).toList());
  }
}
