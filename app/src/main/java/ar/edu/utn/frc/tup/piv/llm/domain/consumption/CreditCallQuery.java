package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Map;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Filtros físicos distintos del pagador financiero.
 * @param period período acotado
 * @param filters filtros opcionales allowlisted
 * @param cursor página exclusiva
 * @param limit máximo 100 */
public record CreditCallQuery(ConsumptionFilter period, Map<String, String> filters, String cursor, int limit) {
  /** Identidades UUID, nunca SQL arbitrario. */
  private static final Set<String> IDENTITIES = Set.of("course_cohort_id", "attributed_user_id", "financial_student_id",
      "deployment_id", "attempt_id", "operation_id");
  /** Etiquetas públicas admitidas. */
  private static final Set<String> LABELS = Set.of("domain", "provider", "model");
  /** Longitud máxima de un modelo registrado. */
  private static final int MAX_LABEL_LENGTH = 200;

  /** Valida todo el mapa, no permite elegir columnas. */
  public CreditCallQuery {
    Objects.requireNonNull(period, "period");
    if (ChronoUnit.DAYS.between(period.from(), period.to()) >= CourseConsumptionQuery.MAX_DAYS) {
      throw invalid("from");
    }
    filters = Map.copyOf(filters);
    if (limit < 1 || limit > CreditHistoryQuery.MAX_LIMIT) {
      throw invalid("limit");
    }
    filters.forEach((key, value) -> {
      if (IDENTITIES.contains(key)) {
        try {
          UUID.fromString(value);
        } catch (IllegalArgumentException malformed) {
          throw new InvalidConsumptionParameterException(key, "UUID inválido", malformed);
        }
      } else if (!LABELS.contains(key) || value.isBlank() || value.length() > MAX_LABEL_LENGTH) {
        throw invalid(key);
      }
    });
    if (filters.containsKey("domain")) {
      CourseConsumptionQuery.parseDomain(filters.get("domain"));
    }
  }

  private static InvalidConsumptionParameterException invalid(String field) {
    return new InvalidConsumptionParameterException(field, "Filtro inválido");
  }
}
