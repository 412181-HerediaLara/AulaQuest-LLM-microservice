package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * PDF sin texto digital extraíble.
 */
public class HelpPdfExtractionException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param message mensaje descriptivo del fallo de extracción
   */
  public HelpPdfExtractionException(String message) {
    super(message);
  }

  /**
   * @param message mensaje descriptivo
   * @param cause causa original
   */
  public HelpPdfExtractionException(String message, Throwable cause) {
    super(message, cause);
  }
}
