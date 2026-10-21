package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionPoint;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.springframework.stereotype.Service;

/** Lecturas informativas de cohorte: auditoría obligatoria antes de consultar consumo. */
@Service
public final class CourseConsumptionService {
  /** Un período vacío no simula llamadas. No permite concluir que los costos desconocidos sean gratuitos. */
  private static final ConsumptionTotals EMPTY = new ConsumptionTotals(0, 0, 0, BigDecimal.ZERO);
  /** Consultas del registro físico canónico. */
  private final CourseConsumptionQueryPort queries;
  /** Bitácora existente; su fallo debe impedir exponer los datos. */
  private final UserConsumptionAuditPort audit;
  /** Detalle seguro de filtros. */
  private final ObjectMapper mapper;
  /** Día UTC para períodos en curso. */
  private final Clock clock;

  /** @param queriesParam consultas acotadas
   * @param auditParam bitácora obligatoria
   * @param mapperParam serializador
   * @param clockParam reloj UTC */
  public CourseConsumptionService(CourseConsumptionQueryPort queriesParam, UserConsumptionAuditPort auditParam,
      ObjectMapper mapperParam, Clock clockParam) {
    queries = queriesParam;
    audit = auditParam;
    mapper = mapperParam;
    clock = clockParam;
  }

  /** @param query alcance autorizado
   * @param actor identidad confiable
   * @return totales y consumo por protocolo, no fondos */
  public Summary summary(CourseConsumptionQuery query, CallerIdentity actor) {
    audit(query, actor, "summary", null);
    var providers = queries.byProvider(query);
    // Una sola lectura SQL: un insert concurrente no puede desalinear total y desglose.
    var total = providers.stream().map(ProviderConsumption::totals).reduce(EMPTY,
        (left, right) -> new ConsumptionTotals(left.calls() + right.calls(),
            left.tokensIn() + right.tokensIn(), left.tokensOut() + right.tokensOut(),
            left.costUsd().add(right.costUsd())));
    return new Summary(total, providers);
  }

  /** @param query alcance autorizado
   * @param actor identidad confiable
   * @return dominios del período */
  public List<DomainConsumption> domains(CourseConsumptionQuery query, CallerIdentity actor) {
    audit(query, actor, "domains", null);
    return queries.byDomain(query);
  }

  /** @param query alcance autorizado
   * @param granularity agrupación validada
   * @param actor identidad confiable
   * @return serie ordenada, completando solo períodos sin registros */
  public List<ConsumptionPoint> timeseries(CourseConsumptionQuery query, Granularity granularity, CallerIdentity actor) {
    audit(query, actor, "timeseries", granularity);
    var totals = new HashMap<LocalDate, ConsumptionTotals>();
    queries.timeseries(query, granularity).forEach(row -> totals.put(row.periodStart(), row.totals()));
    var points = new ArrayList<ConsumptionPoint>();
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    LocalDate start = granularity.start(query.filter().from());
    while (!start.isAfter(query.filter().to())) {
      LocalDate end = granularity.end(start);
      points.add(new ConsumptionPoint(start, end, totals.getOrDefault(start, EMPTY), !end.isBefore(today)));
      start = granularity.next(start);
    }
    return List.copyOf(points);
  }

  private void audit(CourseConsumptionQuery query, CallerIdentity actor, String operation, Granularity granularity) {
    var details = mapper.createObjectNode().put("course_cohort_id", query.courseCohortId().toString())
        .put("from", query.filter().from().toString()).put("to", query.filter().to().toString())
        .put("include_non_ai", query.filter().includeNonAi()).put("provider", query.provider())
        .put("domain", query.domain() == null ? null : query.domain().wire())
        .put("granularity", granularity == null ? null : granularity.wire());
    audit.record("consumption.course." + operation + ".queried", "ai-consumption-course", query.courseCohortId(),
        actor, details.toString());
  }

  /** @param totals subtotal conocido
   * @param providers consumo por protocolo */
  public record Summary(ConsumptionTotals totals, List<ProviderConsumption> providers) {
    /** Copia defensiva. */
    public Summary {
      providers = List.copyOf(providers);
    }
  }
}
