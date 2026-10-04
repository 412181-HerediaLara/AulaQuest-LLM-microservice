package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Falla de persistencia acotada a la administración de asignaciones de modelos. */
public final class ModelAssignmentPersistenceException extends RuntimeException {
  /** Identificador de serialización de la excepción. */
  private static final long serialVersionUID = 1L;

  /** @param cause causa de infraestructura, preservada solo para logging interno. */
  public ModelAssignmentPersistenceException(Throwable cause) {
    super(cause);
  }
}
