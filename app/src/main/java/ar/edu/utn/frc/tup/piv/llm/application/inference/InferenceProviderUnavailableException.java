package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;

/** El proveedor no generó y puede volver a intentarse (breaker propio abierto,
 * 429 o tope diario): la operación espera en vez de fallar, sin cobro. */
public class InferenceProviderUnavailableException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  /** Por qué espera la operación. */
  private final WaitReason waitReason;

  /** @param reasonParam por qué espera la operación
   * @param cause falla original, sin el pedido */
  public InferenceProviderUnavailableException(WaitReason reasonParam, Throwable cause) {
    super(reasonParam.name(), cause);
    this.waitReason = reasonParam;
  }

  /** @return por qué espera la operación */
  public WaitReason reason() {
    return waitReason;
  }
}
