package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** La respuesta del modelo no es un ChangeSet schema v1 válido. */
public final class InvalidAuthoringChangeSetException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param detail motivo seguro del rechazo */
  public InvalidAuthoringChangeSetException(String detail) {
    super(detail);
  }

  /** @param detail motivo seguro del rechazo
   * @param cause error de parseo que no se expone */
  public InvalidAuthoringChangeSetException(String detail, Throwable cause) {
    super(detail, cause);
  }
}
