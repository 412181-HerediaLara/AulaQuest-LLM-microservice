package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionPoint;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionDomainException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Consultas de consumo y costo de IA para el administrador. */
@Service
public class AiConsumptionService {
  /** Totales de un periodo sin llamadas. */
  private static final ConsumptionTotals NO_CALLS =
      new ConsumptionTotals(0, 0, 0, BigDecimal.ZERO);

  /** Lecturas agregadas del registro de llamadas. */
  private final AiConsumptionQueryPort queries;

  /** @param queriesParam lecturas agregadas del registro de llamadas */
  public AiConsumptionService(AiConsumptionQueryPort queriesParam) {
    this.queries = queriesParam;
  }

  /** @param filter rango y cursos sin IA
   * @return un item por dominio, del que mas cuesta al que menos */
  public List<DomainConsumption> domains(ConsumptionFilter filter) {
    return queries.byDomain(filter);
  }

  /** @param filter rango y cursos sin IA
   * @param domainText dominio recibido en la ruta
   * @return el detalle del dominio; en cero si no hubo llamadas
   * @throws UnknownConsumptionDomainException si no es un dominio conocido */
  public DomainDetail domain(ConsumptionFilter filter, String domainText) {
    AiCallDomain domain = parse(domainText);
    DomainConsumption summary =
        queries.byDomain(filter).stream()
            .filter(item -> item.domain().equals(domain.wire()))
            .findFirst()
            .orElseGet(() -> empty(domain));
    return new DomainDetail(
        summary,
        queries.latency(filter, domain),
        queries.byModel(filter, domain));
  }

  /** Arma la serie con todos los periodos del rango, aun los sin consumo.
   * @param query rango, agrupacion y dominio opcional
   * @param today dia de hoy en UTC, para marcar el periodo en curso
   * @return un punto por periodo, del mas antiguo al mas nuevo */
  public List<ConsumptionPoint> timeseries(TimeseriesQuery query, LocalDate today) {
    Map<LocalDate, ConsumptionTotals> byStart = new HashMap<>();
    for (PeriodConsumption period : queries.timeseries(query)) {
      byStart.put(period.periodStart(), period.totals());
    }
    Granularity granularity = query.granularity();
    List<ConsumptionPoint> points = new ArrayList<>();
    LocalDate start = granularity.start(query.filter().from());
    while (!start.isAfter(query.filter().to())) {
      LocalDate end = granularity.end(start);
      points.add(
          new ConsumptionPoint(
              start, end, byStart.getOrDefault(start, NO_CALLS), !end.isBefore(today)));
      start = granularity.next(start);
    }
    return points;
  }

  /** @param domainText dominio recibido, o nulo para el total
   * @return el dominio, o {@code null} si no se pidio ninguno
   * @throws UnknownConsumptionDomainException si no es un dominio conocido */
  public AiCallDomain optionalDomain(String domainText) {
    if (domainText == null || domainText.isBlank()) {
      return null;
    }
    return parse(domainText);
  }

  private static AiCallDomain parse(String domainText) {
    try {
      return AiCallDomain.parse(domainText);
    } catch (IllegalArgumentException exception) {
      throw new UnknownConsumptionDomainException(domainText, exception);
    }
  }

  private static DomainConsumption empty(AiCallDomain domain) {
    return new DomainConsumption(
        domain.wire(), new ConsumptionTotals(0, 0, 0, BigDecimal.ZERO), 0, 0);
  }
}
