package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;

/** Reconoce solo el éxito de una inferencia real admitida en HALF_OPEN. */
final class RecoveryObservation {
  private RecoveryObservation() { }

  /** @param breaker breaker del candidato
   * @return si el candidato estaba en ventana de prueba */
  static boolean isProbe(CircuitBreaker breaker) {
    return breaker != null && breaker.getState() == CircuitBreaker.State.HALF_OPEN;
  }

  /** @param operation operación que recibió la respuesta
   * @param probe estado previo a la adquisición del permiso */
  static void succeeded(TutorOperation operation, boolean probe) {
    if (probe && operation != null) {
      operation.markRecoverySucceeded();
    }
  }
}
