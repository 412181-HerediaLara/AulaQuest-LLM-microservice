package ar.edu.utn.frc.tup.piv.fixtures.application.exception;

/** El recurso consultado no existe en el simulador. */
public final class ResourceNotFoundException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /**
   * @param message detalle público del error
   */
  public ResourceNotFoundException(String message) {
    super(message);
  }
}
