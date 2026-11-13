package ar.edu.utn.frc.tup.piv.llm.domain.help;

/** Ruta de pantalla inválida o lote con guías inexistentes. */
public class HelpInvalidRouteException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param message mensaje para quien llama, sin datos internos
   */
  public HelpInvalidRouteException(String message) {
    super(message);
  }
}
