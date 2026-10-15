package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** La política vigente del evaluador no está disponible para admitir trabajo. */
public final class EvaluatorUnavailableException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle seguro de la indisponibilidad */
  public EvaluatorUnavailableException(String message) {
    super(message);
  }

  /** @param message detalle seguro de la indisponibilidad
   * @param cause causa técnica original */
  public EvaluatorUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
