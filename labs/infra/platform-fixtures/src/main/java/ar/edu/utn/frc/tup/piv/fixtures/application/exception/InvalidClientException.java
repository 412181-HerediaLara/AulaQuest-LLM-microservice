package ar.edu.utn.frc.tup.piv.fixtures.application.exception;

/** Las credenciales M2M no corresponden a un cliente fixture registrado. */
public final class InvalidClientException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /**
   * @param message detalle público del error
   */
  public InvalidClientException(String message) {
    super(message);
  }
}
