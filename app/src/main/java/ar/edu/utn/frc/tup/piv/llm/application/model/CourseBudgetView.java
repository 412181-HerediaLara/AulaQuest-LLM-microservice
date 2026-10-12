package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.UUID;

/** Bolsa de un curso con lo consumido en el.
 * @param courseCohortId curso-cohorte
 * @param current total vigente, o {@code null} si el curso no tiene bolsa
 * @param allocatedUsd suma vigente asignada a los alumnos
 * @param consumedUsd costo estimado consumido en el curso */
public record CourseBudgetView(
    UUID courseCohortId,
    CourseBudgetEntry current,
    BigDecimal allocatedUsd,
    BigDecimal consumedUsd) {

  /** @return la bolsa: total fijado (cero sin bolsa) y lo asignado */
  public CoursePool pool() {
    BigDecimal total = current == null ? BigDecimal.ZERO : current.totalUsd();
    return new CoursePool(total, allocatedUsd);
  }
}
