package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.UUID;

// Lo asignado y consumido por un usuario en un curso.
/** @param userId usuario, solo su identificador
 * @param courseCohortId curso-cohorte
 * @param allocatedUsd total asignado; cero para un profesor
 * @param consumedUsd costo estimado exacto
 * @param calls cantidad de llamadas
 * @param tokens tokens de entrada y salida */
public record UserConsumption(
    UUID userId,
    UUID courseCohortId,
    BigDecimal allocatedUsd,
    BigDecimal consumedUsd,
    long calls,
    long tokens) {

  /** @param professor si es profesor, que no recibe dinero asignado
   * @return lo asignado menos lo consumido; cero para un profesor */
  public BigDecimal remainingUsd(boolean professor) {
    return professor ? BigDecimal.ZERO : allocatedUsd.subtract(consumedUsd);
  }
}
