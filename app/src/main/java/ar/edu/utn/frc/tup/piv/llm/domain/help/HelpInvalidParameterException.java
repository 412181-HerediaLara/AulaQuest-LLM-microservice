package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * Parámetro de consulta de ayuda con un valor no reconocido.
 */
public class HelpInvalidParameterException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param message mensaje para quien llama, sin datos internos
   */
  public HelpInvalidParameterException(String message) {
    super(message);
  }
}
