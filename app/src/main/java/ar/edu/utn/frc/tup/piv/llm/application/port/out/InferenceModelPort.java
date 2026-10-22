package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import java.math.BigDecimal;
import java.util.Optional;

/** Modelo de la función PRACTICAL_GRADER, por el AI Gateway. */
public interface InferenceModelPort {

  /** Rechazo sin cobro: InferenceProviderRejectedException; enviado sin
   * respuesta: InferenceOutcomeUnknownException.
   * @param key identidad, para que el proveedor pueda reconciliar después
   * @param payload pedido
   * @return la respuesta del proveedor */
  Reply invoke(InferenceKey key, InferenceOperation.Payload payload);

  /** @param key identidad de una operación despachada
   * @return la respuesta registrada, si el proveedor la tiene */
  Optional<Reply> lookup(InferenceKey key);

  /** @param text salida original del modelo
   * @param truncated si el proveedor cortó la salida
   * @param costUsd costo de la llamada
   * @param providerReported si el costo lo informó el proveedor */
  record Reply(String text, boolean truncated, BigDecimal costUsd, boolean providerReported) { }
}
