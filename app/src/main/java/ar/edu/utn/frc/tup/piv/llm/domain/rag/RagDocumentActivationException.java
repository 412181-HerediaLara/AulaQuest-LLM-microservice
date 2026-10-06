package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** La versión de material no puede activarse (HU #4008): no tiene fragmentos
 * indexados, o ya existe una versión más nueva activa en la cohorte. */
public final class RagDocumentActivationException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /** @param reason motivo legible del rechazo */
  public RagDocumentActivationException(String reason) {
    super(reason);
  }
}
