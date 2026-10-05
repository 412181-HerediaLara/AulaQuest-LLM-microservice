package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Se intentó una transición de versión de material que la tabla de
 * {@link MaterialVersionState} no autoriza (#3981). */
public class InvalidMaterialVersionTransitionException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Estado actual de la versión. */
  private final MaterialVersionState fromState;

  /** Estado pedido, o {@code null} si no se indicó. */
  private final MaterialVersionState toState;

  /** @param fromParam estado actual
   * @param toParam estado pedido, o {@code null} */
  public InvalidMaterialVersionTransitionException(
      MaterialVersionState fromParam, MaterialVersionState toParam) {
    super("Transición de versión de material no permitida: " + fromParam + " -> " + toParam);
    this.fromState = fromParam;
    this.toState = toParam;
  }

  /** @return estado actual de la versión */
  public MaterialVersionState from() {
    return fromState;
  }

  /** @return estado pedido, o {@code null} */
  public MaterialVersionState to() {
    return toState;
  }
}
