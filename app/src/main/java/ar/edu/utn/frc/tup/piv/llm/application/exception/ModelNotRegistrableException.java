package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Modelo que el proveedor no ofrece o el servidor no habilita: 400
 * {@code validation_error} con el campo para marcarlo en el formulario. */
public class ModelNotRegistrableException extends RuntimeException {
  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** @param message mensaje para el usuario */
  public ModelNotRegistrableException(String message) {
    super(message);
  }

  /** @return campo del formulario con el modelo rechazado */
  public String field() {
    return "model_id";
  }
}
