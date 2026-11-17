package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Modo económico persistido de una cohorte (credit_economy_cohorts). Lo
 * consulta el gateway para no despachar sin débito en una cohorte MANAGED. */
@FunctionalInterface
public interface CreditEconomyModePort {

  /** @param courseCohortId cohorte del despacho
   * @return true si la cohorte ya pasó a MANAGED; una cohorte sin checkpoint
   *     o en TRACKING devuelve false */
  boolean managed(UUID courseCohortId);
}
