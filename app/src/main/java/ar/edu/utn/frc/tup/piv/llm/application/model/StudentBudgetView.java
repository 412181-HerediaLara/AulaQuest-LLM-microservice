package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.UUID;

/** Lo asignado y consumido por un alumno en un curso.
 * @param studentId alumno
 * @param allocatedUsd total asignado
 * @param consumedUsd costo estimado consumido */
public record StudentBudgetView(
    UUID studentId, BigDecimal allocatedUsd, BigDecimal consumedUsd) {

  /** @return lo asignado menos lo consumido; negativo si se gasto de mas */
  public BigDecimal remainingUsd() {
    return allocatedUsd.subtract(consumedUsd);
  }
}
