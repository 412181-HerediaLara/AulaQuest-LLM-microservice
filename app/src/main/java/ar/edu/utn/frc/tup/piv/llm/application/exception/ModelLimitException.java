package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Un proveedor ya tiene sus 3 modelos registrados: 409 (ADR-027). */
public class ModelLimitException extends RuntimeException {
  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** @param message mensaje para el usuario */
  public ModelLimitException(String message) {
    super(message);
  }
}
