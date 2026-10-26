package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionPoint;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.StudentUsagePage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseStudentUsageQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

/** Lecturas de cohorte, con auditoría antes de consultar consumo. */
@Service
public final class CourseConsumptionService {
  /** Un período vacío no implica gratuidad de costos desconocidos. */
  private static final ConsumptionTotals EMPTY = new ConsumptionTotals(0, 0, 0, BigDecimal.ZERO);
  /** Consultas del registro físico canónico. */
  private final CourseConsumptionQueryPort queries;
  /** Bitácora existente; su fallo debe impedir exponer los datos. */
  private final UserConsumptionAuditPort auditLog;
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
    auditLog = auditParam;
    mapper = mapperParam;
    clock = clockParam;
  }

  /** @param query alcance autorizado
   * @param actor identidad confiable
   * @return totales y consumo por protocolo, no fondos */
  public Summary summary(CourseConsumptionQuery query, CallerIdentity actor) {
    audit(query, actor, "summary", null);
    var providers = queries.byProvider(query);
    // Un snapshot SQL mantiene alineados total y desglose.
    var total = providers.stream().map(ProviderConsumption::totals).reduce(EMPTY,
        (left, right) -> new ConsumptionTotals(left.calls() + right.calls(),
            left.tokensIn() + right.tokensIn(), left.tokensOut() + right.tokensOut(),
            left.costUsd().add(right.costUsd())));
    return new Summary(total, providers, Objects.requireNonNullElse(queries.personalKeys(query), EMPTY));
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

  /** @param query cohorte, período y página autorizados
   * @param actor identidad confiable
   * @return la página de alumnos con uso del tutor; lista vacía si no hubo */
  public StudentUsagePage students(CourseStudentUsageQuery query, CallerIdentity actor) {
    var details = mapper.createObjectNode().put("course_cohort_id", query.courseCohortId().toString())
        .put("from", query.filter().from().toString()).put("to", query.filter().to().toString())
        .put("include_non_ai", query.filter().includeNonAi())
        .put("page", query.page()).put("size", query.size());
    auditLog.record("consumption.course.students.queried", "ai-consumption-course", query.courseCohortId(),
        actor, details.toString());
    var rows = queries.students(query);
    boolean hasMore = rows.size() > query.size();
    return new StudentUsagePage(hasMore ? rows.subList(0, query.size()) : rows, hasMore,
        queries.studentCount(query));
  }

  private void audit(CourseConsumptionQuery query, CallerIdentity actor, String operation, Granularity granularity) {
    var details = mapper.createObjectNode().put("course_cohort_id", query.courseCohortId().toString())
        .put("from", query.filter().from().toString()).put("to", query.filter().to().toString())
        .put("include_non_ai", query.filter().includeNonAi()).put("provider", query.provider())
        .put("domain", query.domain() == null ? null : query.domain().wire())
        .put("granularity", granularity == null ? null : granularity.wire());
    auditLog.record("consumption.course." + operation + ".queried", "ai-consumption-course", query.courseCohortId(),
        actor, details.toString());
  }

  /** @param totals subtotal conocido de la plataforma
   * @param providers consumo por protocolo
   * @param personalKeys lo gastado con keys personales de docentes, aparte */
  public record Summary(ConsumptionTotals totals, List<ProviderConsumption> providers, ConsumptionTotals personalKeys) {
    /** Copia defensiva. */
    public Summary {
      providers = List.copyOf(providers);
    }

    /** Sin keys personales.
     * @param totalsParam totales de la plataforma
     * @param providersParam desglose por protocolo */
    public Summary(ConsumptionTotals totalsParam, List<ProviderConsumption> providersParam) {
      this(totalsParam, providersParam, EMPTY);
    }
  }
}
