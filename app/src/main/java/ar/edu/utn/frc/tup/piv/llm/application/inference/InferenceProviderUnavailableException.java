package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;

/** El proveedor no generó y puede reintentarse (breaker, 429, 5xx, corte o
 * tope diario): la operación espera en vez de fallar, sin cobro. */
public class InferenceProviderUnavailableException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  /** Por qué espera la operación. */
  private final WaitReason waitReason;
  /** Qué falló, sin mensajes del proveedor; {@code null} si no se sabe. */
  private final String failureSummary;

  /** @param reasonParam por qué espera la operación
   * @param cause falla original, sin el pedido */
  public InferenceProviderUnavailableException(WaitReason reasonParam, Throwable cause) {
    this(reasonParam, null, cause);
  }

  /** @param reasonParam por qué espera la operación
   * @param summaryParam qué falló (p. ej. {@code HTTP 502}), sin mensajes
   * @param cause falla original, sin el pedido */
  public InferenceProviderUnavailableException(WaitReason reasonParam, String summaryParam, Throwable cause) {
    super(reasonParam.name(), cause);
    this.waitReason = reasonParam;
    this.failureSummary = summaryParam;
  }

  /** @return por qué espera la operación */
  public WaitReason reason() {
    return waitReason;
  }

  /** @return qué falló, seguro de mostrar, o {@code null} */
  public String summary() {
    return failureSummary;
  }
}
