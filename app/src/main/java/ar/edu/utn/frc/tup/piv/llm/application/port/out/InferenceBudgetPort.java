package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import java.math.BigDecimal;

/** Bolsa de presupuesto de la inferencia: reserva al aceptar, libera si no hubo
 * cobro, liquida con el costo real y mantiene la reserva mientras sea incierto. */
public interface InferenceBudgetPort {

  /** Idempotente por operación: si ya tiene reserva, la conserva.
   * @param key operación
   * @param estimatedUsd costo estimado
   * @return si quedó reservado (false = presupuesto agotado) */
  boolean reserve(InferenceKey key, BigDecimal estimatedUsd);

  /** @param key operación sin cobro */
  void release(InferenceKey key);

  /** @param key operación cobrada
   * @param actualUsd costo real */
  void settle(InferenceKey key, BigDecimal actualUsd);
}
