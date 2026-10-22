package ar.edu.utn.frc.tup.piv.llm.application.inference;

/** El proveedor rechazó el pedido antes de generar: no hubo cobro. */
public class InferenceProviderRejectedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message motivo del proveedor, sin el pedido */
  public InferenceProviderRejectedException(String message) {
    super(message);
  }

  /** @param message motivo del proveedor, sin el pedido
   * @param cause falla original */
  public InferenceProviderRejectedException(String message, Throwable cause) {
    super(message, cause);
  }
}
