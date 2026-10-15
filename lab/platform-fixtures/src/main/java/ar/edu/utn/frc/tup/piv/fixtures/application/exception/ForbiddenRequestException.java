package ar.edu.utn.frc.tup.piv.fixtures.application.exception;

/** El cliente está autenticado, pero no puede pedir esa audiencia o ese scope. */
public final class ForbiddenRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /**
   * @param message detalle público del error
   */
  public ForbiddenRequestException(String message) {
    super(message);
  }
}
