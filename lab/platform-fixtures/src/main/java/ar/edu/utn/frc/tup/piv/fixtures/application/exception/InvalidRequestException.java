package ar.edu.utn.frc.tup.piv.fixtures.application.exception;

/** La solicitud no cumple el contrato esperado. */
public final class InvalidRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /**
   * @param message detalle público del error
   */
  public InvalidRequestException(String message) {
    super(message);
  }

  /**
   * @param message detalle público del error
   * @param cause causa original
   */
  public InvalidRequestException(String message, Throwable cause) {
    super(message, cause);
  }
}
