package ar.edu.utn.frc.tup.piv.fixtures.domain.model;

/**
 * Rol de un usuario dentro de una cohorte. Define lectura y escritura
 * según la membresía consumida por courses-service.
 */
public enum CohortRole {
  /** Gestor académico: lectura y escritura. */
  GESTOR(true, true),
  /** Docente: lectura y escritura. */
  PROFESSOR(true, true),
  /** Docente de solo lectura, usado para pruebas. */
  PROFESSOR_READ_ONLY(true, false);

  /** Indica si el rol permite leer. */
  private final boolean readable;
  /** Indica si el rol permite escribir. */
  private final boolean writable;

  CohortRole(boolean readableParam, boolean writableParam) {
    this.readable = readableParam;
    this.writable = writableParam;
  }

  /** @return {@code true} si el rol permite leer la cohorte. */
  public boolean canRead() {
    return readable;
  }

  /** @return {@code true} si el rol permite escribir en la cohorte. */
  public boolean canWrite() {
    return writable;
  }
}
