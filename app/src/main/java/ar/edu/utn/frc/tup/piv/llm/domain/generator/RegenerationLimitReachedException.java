package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Lanzada al alcanzar el límite máximo de regeneraciones por pregunta.
 */
public class RegenerationLimitReachedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Límite configurado de regeneraciones permitidas. */
  private final int maxLimit;

  /**
   * Crea la excepción indicando el límite alcanzado.
   *
   * @param limitParam cantidad máxima permitida
   */
  public RegenerationLimitReachedException(int limitParam) {
    super("Se alcanzó el límite de " + limitParam + " regeneraciones permitidas");
    this.maxLimit = limitParam;
  }

  /**
   * Retorna el límite máximo de regeneraciones.
   *
   * @return límite configurado
   */
  public int limit() {
    return maxLimit;
  }
}
