package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Nombre o URL ya usados por otro proveedor del mismo alcance: 409 con el
 * campo para marcarlo en el formulario (ADR-027 §11). */
public class CredentialConflictException extends RuntimeException {
  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** Campo del formulario en conflicto: {@code display_name} o {@code baseUrl}. */
  private final String conflictField;

  /** @param fieldParam campo en conflicto
   * @param message mensaje para el usuario */
  public CredentialConflictException(String fieldParam, String message) {
    super(message);
    this.conflictField = fieldParam;
  }

  /** @return campo en conflicto */
  public String field() {
    return conflictField;
  }
}
