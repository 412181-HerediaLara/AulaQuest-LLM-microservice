package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Objects;

/** Cuándo vuelven a cero las preguntas del cuaderno: el período, el día
 * (semana: 1 = lunes … 7; mes: 1..28 o 0 = último día) y la hora local.
 * @param period cada cuánto se reinicia
 * @param day día del reinicio; se ignora si es por día
 * @param minuteOfDay minuto del día del reinicio, 0..1439 */
public record ResetSchedule(InteractionPeriod period, int day, int minuteOfDay) {
  /** Último día del mes. */
  public static final int LAST_DAY = 0;
  /** Minutos de un día. */
  public static final int MINUTES_PER_DAY = 24 * 60;
  /** Segundos de un minuto. */
  private static final long SECONDS_PER_MINUTE = 60L;
  /** Último día que se puede elegir en el mes. */
  public static final int MAX_MONTH_DAY = 28;

  /** Exige un día y una hora válidos para el período. */
  public ResetSchedule {
    Objects.requireNonNull(period, "period");
    if (minuteOfDay < 0 || minuteOfDay >= MINUTES_PER_DAY || !validDay(period, day)) {
      throw new IllegalArgumentException("Día u hora de reinicio fuera de rango");
    }
  }

  /** @param period período
   * @return lunes, día 1 o cada día, a las 00:00 */
  public static ResetSchedule standard(InteractionPeriod period) {
    return new ResetSchedule(period, standardDay(period), 0);
  }

  /** @param period período
   * @return el día por defecto del período */
  public static int standardDay(InteractionPeriod period) {
    return period == InteractionPeriod.DAILY ? 0 : 1;
  }

  /** @param period período
   * @param day día candidato
   * @return si el día sirve para el período */
  public static boolean validDay(InteractionPeriod period, int day) {
    return switch (period) {
      case DAILY -> day == 0;
      case WEEKLY -> day >= 1 && day <= DayOfWeek.values().length;
      case MONTHLY -> day >= LAST_DAY && day <= MAX_MONTH_DAY;
    };
  }

  /** @param now ahora, en la zona del curso
   * @return cuándo empezó la ventana que contiene a {@code now} */
  public ZonedDateTime windowStart(ZonedDateTime now) {
    ZonedDateTime candidate = boundaryIn(now.toLocalDate(), now);
    return candidate.isAfter(now) ? previous(candidate) : candidate;
  }

  /** @param now ahora, en la zona del curso
   * @return cuándo empieza la ventana siguiente */
  public ZonedDateTime nextReset(ZonedDateTime now) {
    ZonedDateTime start = windowStart(now);
    return switch (period) {
      case DAILY -> start.plusDays(1);
      case WEEKLY -> start.plusWeeks(1);
      case MONTHLY -> at(monthDay(YearMonth.from(start).plusMonths(1)), start);
    };
  }

  /** @return la hora local del reinicio */
  public LocalTime time() {
    return LocalTime.ofSecondOfDay(minuteOfDay * SECONDS_PER_MINUTE);
  }

  private ZonedDateTime boundaryIn(LocalDate today, ZonedDateTime zone) {
    return switch (period) {
      case DAILY -> at(today, zone);
      case WEEKLY -> at(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.of(day))), zone);
      case MONTHLY -> at(monthDay(YearMonth.from(today)), zone);
    };
  }

  private ZonedDateTime previous(ZonedDateTime boundary) {
    return switch (period) {
      case DAILY -> boundary.minusDays(1);
      case WEEKLY -> boundary.minusWeeks(1);
      case MONTHLY -> at(monthDay(YearMonth.from(boundary).minusMonths(1)), boundary);
    };
  }

  private LocalDate monthDay(YearMonth month) {
    return day == LAST_DAY ? month.atEndOfMonth() : month.atDay(day);
  }

  private ZonedDateTime at(LocalDate date, ZonedDateTime zone) {
    return ZonedDateTime.of(date, time(), zone.getZone());
  }
}
