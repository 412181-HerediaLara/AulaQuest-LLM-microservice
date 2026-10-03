package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

/** Disponibilidad de un proveedor (EP-08, H04-03): el Round Robin salta los que
 * tienen el breaker abierto sin llamarlos. La implementa H04-04. */
@FunctionalInterface
public interface ModerationAvailabilityPort {

  /** @param provider id del proveedor (ej. omni-moderation, llama-guard)
   * @return true si puede recibir llamadas, false si el breaker está abierto */
  boolean isAvailable(String provider);
}
