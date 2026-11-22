package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;

/** Día y hora en que vuelven a cero las preguntas del cuaderno.
 * @param day semana: 1 a 7 (lunes = 1); mes: 1 a 31 o 0 = último día; día: null
 * @param hour hora, de 0 a 23
 * @param minute minutos, de 0 a 59 */
public record NotebookResetTime(Integer day, int hour, int minute) {
  /** Último día del mes. */
  public static final int LAST_DAY = 0;
  /** Día más alto del mes; en un mes más corto rige su último día. */
  public static final int MAX_MONTH_DAY = 31;
  /** A las 00:00, los lunes o el día 1: lo que regía antes de poder elegirlo. */
  public static final NotebookResetTime MIDNIGHT = new NotebookResetTime(null, 0, 0);
  /** Última hora del día. */
  private static final int MAX_HOUR = 23;
  /** Último minuto de la hora. */
  private static final int MAX_MINUTE = 59;

  /** Exige hora y minutos válidos y un día que exista en algún período. */
  public NotebookResetTime {
    if (hour < 0 || hour > MAX_HOUR || minute < 0 || minute > MAX_MINUTE) {
      throw new IllegalArgumentException("La hora del reinicio no es válida");
    }
    if (day != null && (day < LAST_DAY || day > MAX_MONTH_DAY)) {
      throw new IllegalArgumentException("El día del reinicio no es válido");
    }
  }

  /** @param period período de las preguntas
   * @return si el día corresponde al período */
  public boolean fits(InteractionPeriod period) {
    return switch (period) {
      case DAILY -> day == null;
      case WEEKLY -> day != null && day >= 1 && day <= DayOfWeek.values().length;
      case MONTHLY -> day != null;
    };
  }

  /** @param period período de las preguntas
   * @param now momento actual, en la zona del reinicio
   * @return cuándo empezó el período que contiene a {@code now} */
  public ZonedDateTime periodStart(InteractionPeriod period, ZonedDateTime now) {
    ZonedDateTime candidate = at(period, now.toLocalDate(), now);
    return candidate.isAfter(now) ? at(period, previous(period, now.toLocalDate()), now) : candidate;
  }

  /** @param period período de las preguntas
   * @param now momento actual, en la zona del reinicio
   * @return cuándo empieza el período siguiente */
  public ZonedDateTime nextReset(InteractionPeriod period, ZonedDateTime now) {
    LocalDate start = periodStart(period, now).toLocalDate();
    LocalDate next = switch (period) {
      case DAILY -> start.plusDays(1);
      case WEEKLY -> start.plusWeeks(1);
      case MONTHLY -> start.plusMonths(1);
    };
    return at(period, next, now);
  }

  private ZonedDateTime at(InteractionPeriod period, LocalDate reference, ZonedDateTime now) {
    LocalDate date = switch (period) {
      case DAILY -> reference;
      case WEEKLY -> reference.with(TemporalAdjusters.previousOrSame(DayOfWeek.of(weekDay())));
      case MONTHLY -> monthDay(reference);
    };
    return ZonedDateTime.of(date, LocalTime.of(hour, minute), now.getZone());
  }

  private static LocalDate previous(InteractionPeriod period, LocalDate today) {
    return switch (period) {
      case DAILY -> today.minusDays(1);
      case WEEKLY -> today.minusWeeks(1);
      case MONTHLY -> today.minusMonths(1);
    };
  }

  private int weekDay() {
    return fits(InteractionPeriod.WEEKLY) ? day : 1;
  }

  private LocalDate monthDay(LocalDate reference) {
    if (day == null) {
      return reference.withDayOfMonth(1);
    }
    // El 29, 30 o 31 en un mes que no los tiene cae en su último día.
    return day == LAST_DAY ? reference.with(TemporalAdjusters.lastDayOfMonth())
        : reference.withDayOfMonth(Math.min(day, reference.lengthOfMonth()));
  }
}
