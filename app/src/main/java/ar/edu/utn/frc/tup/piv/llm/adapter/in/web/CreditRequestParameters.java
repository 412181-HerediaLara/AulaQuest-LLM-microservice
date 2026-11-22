package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditRosterQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.PlatformCreditQuery;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.ServiceOrganizationAssertion;

/** Parámetros tipados después de resolver identidad; no es prueba de autorización.
 * @param values valores del wire */
record CreditRequestParameters(Map<String, String> values) {
  /** Inicio del período. */
  private static final String FROM = "from";
  /** Fin del período. */
  private static final String TO = "to";
  /** Vista del historial. */
  private static final String VIEW = "view";
  /** Posición exclusiva. */
  private static final String CURSOR = "cursor";
  /** Tamaño de página. */
  private static final String LIMIT = "limit";
  /** Agrupación de la serie física. */
  private static final String GRANULARITY = "granularity";
  /** Tamaño de página predeterminado. */
  private static final int DEFAULT_LIMIT = 20;
  /** Campos de una consulta propia. */
  private static final Set<String> SELF = Set.of("course_cohort_id", FROM, TO);
  /** Parámetros admitidos para plataforma. */
  private static final Set<String> PLATFORM_ALLOWED = Set.of(FROM, TO, GRANULARITY);
  /** Opciones de historia. */
  private static final Set<String> HISTORY = Set.of(VIEW, CURSOR, LIMIT);
  /** Filtros físicos. */
  private static final Set<String> CALL_FILTERS = Set.of("course_cohort_id", "attributed_user_id", "financial_student_id",
      "domain", "provider", "model", "deployment_id", "attempt_id", "operation_id");

  // Copia defensiva del wire antes de validar.
  CreditRequestParameters {
    values = withoutServiceTransport(values);
  }

  // organization_id solo es transporte de un servicio: tiene que coincidir con lo
  // que ServiceOrganizationAssertion reconoce en el request, y nunca llega como
  // filtro físico ni financiero.
  private static Map<String, String> withoutServiceTransport(Map<String, String> values) {
    String key = OrganizationScopeContext.ORGANIZATION_PARAM;
    if (!values.containsKey(key)) {
      return Map.copyOf(values);
    }
    UUID declared;
    try {
      declared = UUID.fromString(values.get(key));
    } catch (IllegalArgumentException malformed) {
      throw new InvalidConsumptionParameterException(key, "UUID inválido", malformed);
    }
    if (ServiceOrganizationAssertion.current().filter(declared::equals).isEmpty()) {
      throw invalid(key);
    }
    var filtered = new LinkedHashMap<>(values);
    filtered.remove(key);
    return Map.copyOf(filtered);
  }

  void validate(boolean admin, boolean history) {
    values.keySet().forEach(key -> {
      if (!SELF.contains(key) && !(admin && "student_id".equals(key)) && !(history && HISTORY.contains(key))
          && !(admin && history && ("attempt_id".equals(key) || "operation_id".equals(key)))) {
        throw invalid(key);
      }
    });
  }

  UUID requiredUuid(String key) {
    UUID value = optionalUuid(key);
    if (value == null) {
      throw invalid(key);
    }
    return value;
  }

  UUID optionalUuid(String key) {
    String value = values.get(key);
    if (value == null) {
      return null;
    }
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException malformed) {
      throw new InvalidConsumptionParameterException(key, "UUID inválido", malformed);
    }
  }

  ConsumptionFilter period(Clock clock, boolean optional) {
    if (optional && !values.containsKey(FROM) && !values.containsKey(TO)) {
      return null;
    }
    var filter = ConsumptionFilter.parse(values.get(FROM), values.get(TO), "true", clock);
    if (ChronoUnit.DAYS.between(filter.from(), filter.to()) >= CourseConsumptionQuery.MAX_DAYS) {
      throw invalid(FROM);
    }
    return filter;
  }

  CreditHistoryQuery history(UUID course, UUID student, boolean admin, Clock clock) {
    CreditHistoryQuery.View view;
    try {
      view = CreditHistoryQuery.View.valueOf(values.getOrDefault(VIEW, "MOVEMENTS").toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException malformed) {
      throw new InvalidConsumptionParameterException(VIEW, "Vista inválida", malformed);
    }
    if (!admin && view == CreditHistoryQuery.View.EVENTS) {
      throw invalid(VIEW);
    }
    return new CreditHistoryQuery(course, student, view, period(clock, true), new CreditHistoryQuery.Page(values.get(CURSOR),
        limit()), new CreditHistoryQuery.References(admin ? optionalUuid("attempt_id") : null,
        admin ? optionalUuid("operation_id") : null));
  }

  CreditCallQuery calls(Clock clock) {
    var filters = new LinkedHashMap<String, String>();
    values.forEach((key, value) -> {
      if (CALL_FILTERS.contains(key)) {
        filters.put(key, value);
      } else if (!Set.of(FROM, TO, CURSOR, LIMIT).contains(key)) {
        throw invalid(key);
      }
    });
    return new CreditCallQuery(period(clock, false), filters, values.get(CURSOR), limit());
  }

  private int limit() {
    try {
      return values.containsKey(LIMIT) ? Integer.parseInt(values.get(LIMIT)) : DEFAULT_LIMIT;
    } catch (NumberFormatException malformed) {
      throw new InvalidConsumptionParameterException(LIMIT, "Límite inválido", malformed);
    }
  }

  CourseCreditQuery course(UUID cohort, UUID student, boolean history, Clock clock) {
    Set<String> allowed = Set.of(FROM, TO, GRANULARITY, CURSOR, LIMIT);
    values.keySet().forEach(key -> {
      if (!allowed.contains(key) && !(history && (VIEW.equals(key) || "student_id".equals(key)))) {
        throw invalid(key);
      }
    });
    CreditHistoryQuery.View view;
    try {
      view = CreditHistoryQuery.View.valueOf(values.getOrDefault(VIEW, "MOVEMENTS").toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException malformed) {
      throw new InvalidConsumptionParameterException(VIEW, "Vista inválida", malformed);
    }
    return new CourseCreditQuery(cohort, student, period(clock, history), Granularity.parse(values.getOrDefault(GRANULARITY, "day")),
        view, new CreditHistoryQuery.Page(values.get(CURSOR), limit()));
  }

  CourseCreditQuery roster(UUID cohort, Clock clock) {
    var allowed = Set.of(FROM, TO, "page", "size", "q", "sort");
    values.keySet().forEach(key -> {
      if (!allowed.contains(key)) {
        throw invalid(key);
      }
    });
    return new CourseCreditQuery(cohort, null, period(clock, false), Granularity.DAY,
        CreditHistoryQuery.View.MOVEMENTS, new CreditHistoryQuery.Page(null, DEFAULT_LIMIT));
  }

  CourseCreditRosterQuery rosterPage() {
    return CourseCreditRosterQuery.parse(values.get("page"), values.get("size"), values.get("q"), values.get("sort"));
  }

  PlatformCreditQuery platform(Clock clock) {
    values.keySet().forEach(key -> {
      if (!PLATFORM_ALLOWED.contains(key)) {
        throw invalid(key);
      }
    });
    return new PlatformCreditQuery(period(clock, false), Granularity.parse(values.getOrDefault(GRANULARITY, "day")));
  }

  private static InvalidConsumptionParameterException invalid(String field) {
    return new InvalidConsumptionParameterException(field, "Parámetro inválido para esta consulta");
  }
}
