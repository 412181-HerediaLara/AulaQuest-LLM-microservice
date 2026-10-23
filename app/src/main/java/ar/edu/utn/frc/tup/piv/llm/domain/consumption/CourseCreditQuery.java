package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Objects;
import java.util.UUID;
import java.time.temporal.ChronoUnit;

/** @param course cohorte autorizada
 * @param student alumno opcional
 * @param period período opcional para historia
 * @param granularity agrupación
 * @param view vista
 * @param page paginación */
public record CourseCreditQuery(UUID course, UUID student, ConsumptionFilter period, Granularity granularity,
    CreditHistoryQuery.View view, CreditHistoryQuery.Page page) {
  /** Preserva las cotas de los contratos de lectura vigentes. */
  public CourseCreditQuery {
    Objects.requireNonNull(course);
    Objects.requireNonNull(granularity);
    Objects.requireNonNull(view);
    Objects.requireNonNull(page);
    if (view == CreditHistoryQuery.View.EVENTS) {
      throw new InvalidConsumptionParameterException("view", "EVENTS permanece exclusivo de ADMIN");
    }
    if (period != null && ChronoUnit.DAYS.between(period.from(), period.to()) >= CourseConsumptionQuery.MAX_DAYS) {
      throw new InvalidConsumptionParameterException("from", "El rango admite hasta 366 días");
    }
  }
  /** @return posición exclusiva */
  public String cursor() {
    return page.cursor();
  }
  /** @return cota de página */
  public int limit() {
    return page.limit();
  }
}
