package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.verification.VerificationResult;

/** Canal aditivo del resultado de verificaciones periódicas (D-108, F5-01).
 * No crea una segunda máquina de estados: F7 conserva VERIFICATION_PENDING.
 * No requiere DDL: llm.event_outbox (V35/V38) ya transporta event_id, topic,
 * message_key, event_type, payload, request_id y traceparent. Persistir
 * corridas de verificación exigiría una migración nueva, p. ej.
 * V59__verification_runs.sql, con autorización explícita del usuario. */
public interface VerificationResultPort {

  /** Encola una sola vez el resultado en la transacción del llamador.
   * @param result resultado de F7 con cohorte, despliegue y causa
   * @param correlation contexto de transporte, fuera del payload público
   * @return true si persistió un evento nuevo; false si ya existía */
  boolean publish(VerificationResult result, NotificationPort.Correlation correlation);
}
