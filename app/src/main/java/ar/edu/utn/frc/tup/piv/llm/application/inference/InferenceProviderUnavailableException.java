package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;

/** El proveedor no generó y puede reintentarse (breaker, 429, 5xx o
 * tope diario): la operación espera en vez de fallar, sin cobro. */
public class InferenceProviderUnavailableException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  /** Por qué espera la operación. */
  private final WaitReason waitReason;
  /** Qué falló, sin mensajes del proveedor; {@code null} si no se sabe. */
  private final String failureSummary;
  /** Si la causa fue un límite de uso del proveedor (429). */
  private final boolean rateLimited;

  /** @param reasonParam por qué espera la operación
   * @param cause falla original, sin el pedido */
  public InferenceProviderUnavailableException(WaitReason reasonParam, Throwable cause) {
    this(reasonParam, null, cause);
  }

  /** @param reasonParam por qué espera la operación
   * @param summaryParam qué falló (p. ej. {@code HTTP 502}), sin mensajes
   * @param cause falla original, sin el pedido */
  public InferenceProviderUnavailableException(WaitReason reasonParam, String summaryParam, Throwable cause) {
    this(reasonParam, summaryParam, cause, false);
  }

  /** @param reasonParam por qué espera la operación
   * @param summaryParam qué falló (p. ej. {@code HTTP 429}), sin mensajes
   * @param cause falla original, sin el pedido
   * @param rateLimitedParam si el proveedor limitó el uso (429) */
  public InferenceProviderUnavailableException(WaitReason reasonParam, String summaryParam, Throwable cause,
      boolean rateLimitedParam) {
    super(reasonParam.name(), cause);
    this.waitReason = reasonParam;
    this.failureSummary = summaryParam;
    this.rateLimited = rateLimitedParam;
  }

  /** @return si el proveedor limitó el uso: conviene pausar toda la fila */
  public boolean rateLimited() {
    return rateLimited;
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
