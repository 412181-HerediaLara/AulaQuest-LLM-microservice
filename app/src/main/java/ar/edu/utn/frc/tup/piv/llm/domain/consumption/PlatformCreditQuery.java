package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Resumen de créditos de toda la plataforma: todas las cohortes juntas.
 * @param period período de la actividad física
 * @param granularity agrupación de la serie */
public record PlatformCreditQuery(ConsumptionFilter period, Granularity granularity) {
  /** Las mismas cotas que el resumen de una cohorte. */
  public PlatformCreditQuery {
    Objects.requireNonNull(period);
    Objects.requireNonNull(granularity);
    if (ChronoUnit.DAYS.between(period.from(), period.to()) >= CourseConsumptionQuery.MAX_DAYS) {
      throw new InvalidConsumptionParameterException("from", "El rango admite hasta 366 días");
    }
  }
}
