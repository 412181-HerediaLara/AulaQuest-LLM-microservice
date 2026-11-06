package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

/**
 * Reglas de negocio e invariantes para Golden Sets de calibración.
 */
public final class GoldenSetRules {

  /**
   * Mínimo de casos etiquetados requeridos para que una corrida de calibración
   * o un borrador sea considerado estadísticamente válido.
   */
  public static final int MIN_GOLDEN_SET_CASES = 3;

  private GoldenSetRules() {
    // Clase de utilidad no instanciable
  }
}
