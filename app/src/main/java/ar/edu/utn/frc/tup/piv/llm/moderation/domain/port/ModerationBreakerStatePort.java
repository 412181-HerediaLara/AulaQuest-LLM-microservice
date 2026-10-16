package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

/** Estado del circuit breaker de un proveedor de moderación, para el panel del
 * Round Robin (H07-03). Solo lectura: no consume permisos del breaker. */
@FunctionalInterface
public interface ModerationBreakerStatePort {

  /** @param provider id del proveedor (ej. omni-moderation, llama-guard)
   * @return CLOSED, HALF_OPEN u OPEN; CLOSED si el proveedor no tiene breaker */
  String breakerState(String provider);
}
