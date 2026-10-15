package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/** Estado activo de una membresía de curso, en las dos formas que informa Cursos. */
final class ActiveStatus {

  private ActiveStatus() { }

  /** @param status estado informado de la membresía
   * @return true si es ACTIVE o ACTIVO */
  static boolean of(String status) {
    return status != null
        && ("ACTIVE".equalsIgnoreCase(status) || "ACTIVO".equalsIgnoreCase(status));
  }
}
