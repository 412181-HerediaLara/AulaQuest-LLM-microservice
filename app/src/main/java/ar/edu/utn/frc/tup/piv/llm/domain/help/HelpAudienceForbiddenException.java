package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * Usuario sin permiso para usar la ayuda.
 */
public class HelpAudienceForbiddenException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param message mensaje descriptivo de la denegación
   */
  public HelpAudienceForbiddenException(String message) {
    super(message);
  }
}
