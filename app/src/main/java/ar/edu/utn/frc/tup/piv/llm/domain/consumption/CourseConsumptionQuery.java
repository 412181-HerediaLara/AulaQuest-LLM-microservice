package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Consulta obligatoriamente acotada a cohorte; no representa autorización.
 * @param courseCohortId cohorte ya autorizada
 * @param filter período UTC y filtro de modo IA
 * @param provider protocolo opcional, nunca dueño de una key
 * @param domain dominio funcional opcional */
public record CourseConsumptionQuery(UUID courseCohortId, ConsumptionFilter filter,
    String provider, AiCallDomain domain) {
  /** Límite de volumen de las nuevas series, sin cambiar las APIs globales. */
  public static final int MAX_DAYS = 366;

  /** Evita consultas globales accidentales y rangos sin cota. */
  public CourseConsumptionQuery {
    Objects.requireNonNull(courseCohortId, "courseCohortId");
    Objects.requireNonNull(filter, "filter");
    if (ChronoUnit.DAYS.between(filter.from(), filter.to()) >= MAX_DAYS) {
      throw new InvalidConsumptionParameterException("from", "El rango admite hasta 366 días inclusivos");
    }
    provider = normalizedProvider(provider);
    if (provider != null && !provider.matches("[a-z0-9][a-z0-9._-]{0,63}")) {
      throw new InvalidConsumptionParameterException("provider", "Proveedor inválido");
    }
  }

  /** @param text filtro público opcional
   * @return dominio validado o null */
  public static AiCallDomain parseDomain(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    try {
      return AiCallDomain.parse(text);
    } catch (IllegalArgumentException failure) {
      throw new InvalidConsumptionParameterException("domain", "Dominio inválido", failure);
    }
  }

  private static String normalizedProvider(String text) {
    return text == null || text.isBlank() ? null : text.trim().toLowerCase(Locale.ROOT);
  }
}
