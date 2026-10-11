package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Filtro comun de toda lectura de consumo de IA.
 * Las fechas son dias UTC y ambas son inclusivas. Los cursos sin IA quedan
 * fuera salvo que se pida lo contrario; el consumo sin curso nunca se filtra.
 * @param from primer dia incluido
 * @param to ultimo dia incluido
 * @param includeNonAi si se incluye el consumo de cursos sin IA */
public record ConsumptionFilter(
    LocalDate from, LocalDate to, boolean includeNonAi) {

  /** Primer anio aceptado en {@code from} y {@code to}. */
  public static final int MIN_YEAR = 2000;

  /** Ultimo anio aceptado en {@code from} y {@code to}. */
  public static final int MAX_YEAR = 2100;

  /** Valida que el rango no este invertido. */
  public ConsumptionFilter {
    if (from.isAfter(to)) {
      throw new InvalidConsumptionParameterException(
          "from", "from no puede ser posterior a to");
    }
  }

  /** @param fromText fecha ISO-8601 inicial, o nula para el inicio del mes
   * @param toText fecha ISO-8601 final, o nula para hoy
   * @param includeNonAiText {@code true} o {@code false}, o nula
   * @param clock reloj que fija el dia de hoy en UTC
   * @return el filtro validado
   * @throws InvalidConsumptionParameterException si algo es invalido */
  public static ConsumptionFilter parse(
      String fromText, String toText, String includeNonAiText, Clock clock) {
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    LocalDate toDate = blank(toText) ? today : date("to", toText);
    LocalDate fromDate =
        blank(fromText) ? toDate.withDayOfMonth(1) : date("from", fromText);
    return new ConsumptionFilter(fromDate, toDate, parseIncludeNonAi(includeNonAiText));
  }

  /** @param text {@code true} o {@code false}, o nulo
   * @return el valor; falso si no se informo
   * @throws InvalidConsumptionParameterException si no es un booleano */
  public static boolean parseIncludeNonAi(String text) {
    if (blank(text)) {
      return false;
    }
    return switch (text.trim().toLowerCase(Locale.ROOT)) {
      case "true" -> true;
      case "false" -> false;
      default ->
          throw new InvalidConsumptionParameterException(
              "include_non_ai", "include_non_ai debe ser true o false");
    };
  }

  /** @return inicio del primer dia, en UTC */
  public Instant fromInstant() {
    return from.atStartOfDay(ZoneOffset.UTC).toInstant();
  }

  /** @return inicio del dia siguiente al ultimo, en UTC (limite exclusivo) */
  public Instant toExclusiveInstant() {
    return to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
  }

  private static boolean blank(String text) {
    return text == null || text.isBlank();
  }

  private static LocalDate date(String name, String text) {
    LocalDate parsed;
    try {
      parsed = LocalDate.parse(text.trim());
    } catch (DateTimeParseException exception) {
      throw new InvalidConsumptionParameterException(
          name, name + " debe ser una fecha ISO-8601 (yyyy-MM-dd)", exception);
    }
    if (parsed.getYear() < MIN_YEAR || parsed.getYear() > MAX_YEAR) {
      throw new InvalidConsumptionParameterException(
          name, name + " debe estar entre los anios " + MIN_YEAR + " y " + MAX_YEAR);
    }
    return parsed;
  }

}
