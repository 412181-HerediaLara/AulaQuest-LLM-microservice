package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.inference;

import java.time.Duration;

/** Plazos de la tabla de operaciones; son configuración, no contrato.
 * @param output conservación de la salida desde el estado terminal (30 días
 *     más el plazo hasta la corrección definitiva que informe Practical)
 * @param idempotency conservación de la marca de idempotencia (1 año)
 * @param dispatchLease plazo tras el cual un DISPATCHED sin cerrar se
 *     reconcilia (proceso caído) */
public record InferenceRetention(Duration output, Duration idempotency, Duration dispatchLease) {

  /** Exige los tres plazos, y el de despacho positivo. */
  public InferenceRetention {
    if (output == null || idempotency == null || dispatchLease == null || output.isZero()
        || output.isNegative() || idempotency.isZero() || idempotency.isNegative()
        || dispatchLease.isZero() || dispatchLease.isNegative()) {
      throw new IllegalArgumentException("retention periods must be positive");
    }
  }
}
