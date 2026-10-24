package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Modelo de la función PRACTICAL_GRADER, por el AI Gateway. */
public interface InferenceModelPort {

  /** @param courseCohortId curso
   * @return si el curso tiene un modelo habilitado para el evaluador de prácticos */
  default boolean available(UUID courseCohortId) {
    return true;
  }

  /** Solo antes de despachar: el alta no depende de esto.
   * @param courseCohortId curso
   * @return false si el breaker propio del evaluador está abierto */
  default boolean ready(UUID courseCohortId) {
    return true;
  }

  /** @param courseCohortId curso
   * @param messages mensajes del pedido
   * @param maxOutputTokens tope de salida pedido, o {@code null}
   * @return costo estimado con el modelo del curso, para reservar */
  default BigDecimal estimateUsd(UUID courseCohortId, List<InferenceOperation.Message> messages,
      Integer maxOutputTokens) {
    return BigDecimal.ZERO;
  }

  /** Rechazo sin cobro: InferenceProviderRejectedException; sin generar y
   * reintentable: InferenceProviderUnavailableException; enviado sin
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
   * @param providerReported si el costo lo informó el proveedor
   * @param run modelo, uso y fin de la generación, o {@code null} */
  record Reply(String text, boolean truncated, BigDecimal costUsd, boolean providerReported, ModelRun run) {

    /** Respuesta sin datos de la llamada.
     * @param textParam salida original
     * @param truncatedParam si se cortó
     * @param costParam costo
     * @param reportedParam si el costo lo informó el proveedor */
    public Reply(String textParam, boolean truncatedParam, BigDecimal costParam, boolean reportedParam) {
      this(textParam, truncatedParam, costParam, reportedParam, null);
    }
  }
}
