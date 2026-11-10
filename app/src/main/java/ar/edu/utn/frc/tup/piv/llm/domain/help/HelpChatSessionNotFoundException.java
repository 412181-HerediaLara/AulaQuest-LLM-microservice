package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.UUID;

/**
 * Sesión de chat inexistente, ajena o de otra
 * organización (404 uniforme).
 */
public class HelpChatSessionNotFoundException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param sessionId identificador de la sesión
   */
  public HelpChatSessionNotFoundException(UUID sessionId) {
    super("Sesión de ayuda no encontrada: " + sessionId);
  }

  /**
   * @param message mensaje descriptivo
   */
  public HelpChatSessionNotFoundException(String message) {
    super(message);
  }
}
