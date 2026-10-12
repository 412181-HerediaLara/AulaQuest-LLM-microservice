package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;

/** Bolsa de un curso: lo fijado y lo ya repartido entre los alumnos.
 * @param totalUsd total fijado por el ADMIN; cero si nunca se fijo
 * @param allocatedUsd suma vigente asignada a los alumnos */
public record CoursePool(BigDecimal totalUsd, BigDecimal allocatedUsd) {

  /** @return lo que todavia se puede asignar */
  public BigDecimal availableUsd() {
    return totalUsd.subtract(allocatedUsd);
  }
}
