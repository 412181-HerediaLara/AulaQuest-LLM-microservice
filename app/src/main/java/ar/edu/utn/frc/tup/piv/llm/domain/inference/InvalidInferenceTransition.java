package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** Se pidió una transición que la máquina de estados no admite. */
public class InvalidInferenceTransition extends IllegalStateException {
  private static final long serialVersionUID = 1L;

  /** Estado desde el que se pidió. */
  private final InferenceStatus fromStatus;
  /** Estado pedido. */
  private final InferenceStatus toStatus;

  /** @param currentParam estado actual
   * @param targetParam estado pedido */
  public InvalidInferenceTransition(InferenceStatus currentParam, InferenceStatus targetParam) {
    super("Inference cannot go from " + currentParam + " to " + targetParam);
    this.fromStatus = currentParam;
    this.toStatus = targetParam;
  }

  /** @return estado actual */
  public InferenceStatus current() {
    return fromStatus;
  }

  /** @return estado pedido */
  public InferenceStatus target() {
    return toStatus;
  }
}
