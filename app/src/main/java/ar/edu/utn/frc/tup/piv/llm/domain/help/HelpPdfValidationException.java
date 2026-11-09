package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * PDF que no cumple formato o tamaño.
 */
public class HelpPdfValidationException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param message mensaje descriptivo del fallo de validación
   */
  public HelpPdfValidationException(String message) {
    super(message);
  }
}
