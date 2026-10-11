package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

/** Monto invalido: negativo, con mas de 4 decimales o fuera de rango (422). */
public class InvalidConsumptionAmountException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message que esta mal del monto
   * @param cause error que lo origino, o {@code null} */
  public InvalidConsumptionAmountException(String message, Throwable cause) {
    super(message, cause);
  }
}
