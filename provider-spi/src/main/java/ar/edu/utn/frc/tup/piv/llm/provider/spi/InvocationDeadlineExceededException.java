package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Señal interna de que el plazo terminó antes de despachar una request física. */
public final class InvocationDeadlineExceededException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Crea una señal sin datos del pedido ni del proveedor. */
  public InvocationDeadlineExceededException() {
    super("Se agotó el plazo de inferencia", null, false, false);
  }
}
