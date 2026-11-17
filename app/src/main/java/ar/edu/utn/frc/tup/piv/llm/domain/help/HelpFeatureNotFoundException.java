package ar.edu.utn.frc.tup.piv.llm.domain.help;

/**
 * La guía no existe en el manual activo, o no hay manual activo.
 */
public class HelpFeatureNotFoundException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /**
   * @param featureNumber número de funcionalidad pedido (ej. 12.3)
   */
  public HelpFeatureNotFoundException(String featureNumber) {
    super("Guía de ayuda no encontrada: " + featureNumber);
  }
}
