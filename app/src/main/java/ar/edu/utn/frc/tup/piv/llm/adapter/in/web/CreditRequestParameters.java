package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Parámetros tipados después de resolver identidad; no es prueba de autorización.
 * @param values valores del wire */
record CreditRequestParameters(Map<String, String> values) {
  /** Inicio del período. */
  private static final String FROM = "from";
  /** Vista del historial. */
  private static final String VIEW = "view";
  /** Posición exclusiva. */
  private static final String CURSOR = "cursor";
  /** Tamaño de página. */
  private static final String LIMIT = "limit";
  /** Tamaño de página predeterminado. */
  private static final int DEFAULT_LIMIT = 20;
  /** Campos de una consulta propia. */
  private static final Set<String> SELF = Set.of("course_cohort_id", FROM, "to");
  /** Opciones de historia. */
  private static final Set<String> HISTORY = Set.of(VIEW, CURSOR, LIMIT);
  /** Filtros físicos. */
  private static final Set<String> CALL_FILTERS = Set.of("course_cohort_id", "attributed_user_id", "financial_student_id",
      "domain", "provider", "model", "deployment_id", "attempt_id", "operation_id");

  // Copia defensiva del wire antes de validar.
  CreditRequestParameters {
    values = withoutServiceTransport(values);
  }

  private static Map<String, String> withoutServiceTransport(Map<String, String> values) {
    String key = OrganizationScopeContext.ORGANIZATION_PARAM;
    if (!values.containsKey(key)) {
      return Map.copyOf(values);
    }
    if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
      throw invalid(key);
    }
    var request = attributes.getRequest();
    if (!"service".equals(request.getHeader(IdentityHeaders.PRINCIPAL_TYPE))
        || !values.get(key).equals(request.getParameter(key))) {
      throw invalid(key);
    }
    try {
      UUID.fromString(values.get(key));
    } catch (IllegalArgumentException malformed) {
      throw new InvalidConsumptionParameterException(key, "UUID inválido", malformed);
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
    if (optional && !values.containsKey(FROM) && !values.containsKey("to")) {
      return null;
    }
    var filter = ConsumptionFilter.parse(values.get(FROM), values.get("to"), "true", clock);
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
      } else if (!Set.of(FROM, "to", CURSOR, LIMIT).contains(key)) {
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
    Set<String> allowed = Set.of(FROM, "to", "granularity", CURSOR, LIMIT);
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
    return new CourseCreditQuery(cohort, student, period(clock, history), Granularity.parse(values.getOrDefault("granularity", "day")),
        view, new CreditHistoryQuery.Page(values.get(CURSOR), limit()));
  }

  private static InvalidConsumptionParameterException invalid(String field) {
    return new InvalidConsumptionParameterException(field, "Parámetro inválido para esta consulta");
  }
}
