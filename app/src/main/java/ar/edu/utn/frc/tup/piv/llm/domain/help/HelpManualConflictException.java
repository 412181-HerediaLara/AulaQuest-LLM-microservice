package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * Otra carga del mismo rol está en curso o ganó la activación.
 */
public class HelpManualConflictException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param message mensaje descriptivo del conflicto
   */
  public HelpManualConflictException(String message) {
    super(message);
  }

  /**
   * @param message mensaje descriptivo del conflicto
   * @param cause error de base de datos que lo originó
   */
  public HelpManualConflictException(String message, Throwable cause) {
    super(message, cause);
  }
}
