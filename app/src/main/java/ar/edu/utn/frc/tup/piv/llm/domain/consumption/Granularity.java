package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Locale;

/** Agrupacion de la evolucion del consumo, en dias UTC.
 * La semana es la ISO: empieza el lunes y termina el domingo. */
public enum Granularity {
  /** Un punto por dia. */
  DAY("day"),
  /** Un punto por semana ISO. */
  WEEK("week"),
  /** Un punto por mes calendario. */
  MONTH("month");

  /** Dias de una semana, para hallar su ultimo dia. */
  private static final int LAST_DAY_OF_WEEK_OFFSET = 6;

  /** Valor recibido y expuesto en el cable. */
  private final String wireValue;

  Granularity(String wireValueParam) {
    this.wireValue = wireValueParam;
  }

  /** @return valor del cable, que tambien es la unidad de {@code date_trunc} */
  public String wire() {
    return wireValue;
  }

  /** @param text valor de la consulta
   * @return la granularidad
   * @throws InvalidConsumptionParameterException si falta o no es valida */
  public static Granularity parse(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidConsumptionParameterException(
          "granularity", "granularity es obligatoria: day, week o month");
    }
    String normalized = text.trim().toLowerCase(Locale.ROOT);
    for (Granularity granularity : values()) {
      if (granularity.wireValue.equals(normalized)) {
        return granularity;
      }
    }
    throw new InvalidConsumptionParameterException(
        "granularity", "granularity debe ser day, week o month");
  }

  /** @param date cualquier dia
   * @return el primer dia del periodo que contiene a {@code date} */
  public LocalDate start(LocalDate date) {
    return switch (this) {
      case DAY -> date;
      case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
      case MONTH -> date.withDayOfMonth(1);
    };
  }

  /** @param start primer dia de un periodo
   * @return el ultimo dia de ese periodo, incluido */
  public LocalDate end(LocalDate start) {
    return switch (this) {
      case DAY -> start;
      case WEEK -> start.plusDays(LAST_DAY_OF_WEEK_OFFSET);
      case MONTH -> start.with(TemporalAdjusters.lastDayOfMonth());
    };
  }

  /** @param start primer dia de un periodo
   * @return el primer dia del periodo siguiente */
  public LocalDate next(LocalDate start) {
    return switch (this) {
      case DAY -> start.plusDays(1);
      case WEEK -> start.plusWeeks(1);
      case MONTH -> start.plusMonths(1);
    };
  }
}
