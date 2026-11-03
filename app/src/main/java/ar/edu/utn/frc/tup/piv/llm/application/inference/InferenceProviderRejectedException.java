package ar.edu.utn.frc.tup.piv.llm.application.inference;

/** El proveedor rechazó el pedido antes de generar: no hubo cobro. */
public class InferenceProviderRejectedException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  /** Qué falló, sin mensajes del proveedor; {@code null} si no se sabe. */
  private final String failureSummary;

  /** @param message motivo del proveedor, sin el pedido */
  public InferenceProviderRejectedException(String message) {
    this(message, null, null);
  }

  /** @param message motivo del proveedor, sin el pedido
   * @param cause falla original */
  public InferenceProviderRejectedException(String message, Throwable cause) {
    this(message, null, cause);
  }

  /** @param message motivo del proveedor, sin el pedido
   * @param summaryParam qué falló (p. ej. {@code HTTP 400}), sin mensajes
   * @param cause falla original */
  public InferenceProviderRejectedException(String message, String summaryParam, Throwable cause) {
    super(message, cause);
    this.failureSummary = summaryParam;
  }

  /** @return qué falló, seguro de mostrar, o {@code null} */
  public String summary() {
    return failureSummary;
  }
}
