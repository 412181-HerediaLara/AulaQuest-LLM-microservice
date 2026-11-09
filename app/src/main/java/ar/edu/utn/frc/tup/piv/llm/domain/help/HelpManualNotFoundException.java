package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.UUID;

/**
 * Manual de ayuda no encontrado.
 */
public class HelpManualNotFoundException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param id identificador del manual no encontrado
   */
  public HelpManualNotFoundException(UUID id) {
    super("Manual de ayuda no encontrado: " + id);
  }

  /**
   * @param message mensaje descriptivo
   */
  public HelpManualNotFoundException(String message) {
    super(message);
  }
}
