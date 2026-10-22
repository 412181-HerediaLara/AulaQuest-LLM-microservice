package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** El modelo devolvió algo que no cumple la forma pedida. No se repara: el
 * trabajo se reintenta y, si sigue igual, falla con su código. */
public class InvalidAuthoringOutputException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message qué regla no se cumplió (sin el contenido del modelo) */
  public InvalidAuthoringOutputException(String message) {
    super(message);
  }

  /** @param message qué regla no se cumplió (sin el contenido del modelo)
   * @param cause error de lectura original */
  public InvalidAuthoringOutputException(String message, Throwable cause) {
    super(message, cause);
  }
}
