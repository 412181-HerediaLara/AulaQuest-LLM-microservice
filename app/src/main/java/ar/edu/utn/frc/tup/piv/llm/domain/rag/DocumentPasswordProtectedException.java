package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/**
 * Fallo permanente por documento protegido o cifrado con contraseña.
 */
public class DocumentPasswordProtectedException extends InvalidDocumentSourceException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle del motivo de rechazo */
  public DocumentPasswordProtectedException(String message) {
    super(message);
  }

  /** @param message detalle del motivo de rechazo
   * @param cause causa original de la excepción */
  public DocumentPasswordProtectedException(String message, Throwable cause) {
    super(message, cause);
  }
}
