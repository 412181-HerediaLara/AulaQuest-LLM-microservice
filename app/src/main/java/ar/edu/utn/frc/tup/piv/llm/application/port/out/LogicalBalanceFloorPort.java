package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/** Lee compromisos bajo la transacción y lock de la escritura administrativa. */
public interface LogicalBalanceFloorPort {
  /** @param course cohorte bloqueada por el llamador
   * @return histórico más retenciones/cargos, sin sumar costo físico */
  Map<UUID, BigDecimal> students(UUID course);

  /** @param course cohorte bloqueada por el llamador
   * @return compromisos de la parte no asignada del curso */
  BigDecimal course(UUID course);

  /** @param course locked cohort
   * @return uncovered source/student obligations;
   *     absent without managed provenance */
  default Map<UUID, BigDecimal> attributionExcess(UUID course) {
    return Map.of();
  }
}
