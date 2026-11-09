package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * PDF que supera el tamaño máximo permitido.
 */
public class HelpPdfTooLargeException extends HelpPdfValidationException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param message mensaje descriptivo del límite
   */
  public HelpPdfTooLargeException(String message) {
    super(message);
  }
}
