package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;

/** Cada cuánto se restablece el límite de interacciones del cuaderno. */
public enum InteractionPeriod {
  /** Todos los días a las 00:00. */
  DAILY,
  /** Los lunes a las 00:00. */
  WEEKLY,
  /** El día 1 de cada mes a las 00:00. */
  MONTHLY;

  /** @param today día de hoy en la zona del curso
   * @return el primer día del período que contiene a hoy */
  public LocalDate start(LocalDate today) {
    return switch (this) {
      case DAILY -> today;
      case WEEKLY -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
      case MONTHLY -> today.withDayOfMonth(1);
    };
  }

  /** @param today día de hoy en la zona del curso
   * @param zone zona en la que se restablece
   * @return cuándo empieza el período siguiente */
  public ZonedDateTime nextReset(LocalDate today, ZoneId zone) {
    LocalDate start = start(today);
    LocalDate next = switch (this) {
      case DAILY -> start.plusDays(1);
      case WEEKLY -> start.plusWeeks(1);
      case MONTHLY -> start.plusMonths(1);
    };
    return next.atStartOfDay(zone);
  }
}
