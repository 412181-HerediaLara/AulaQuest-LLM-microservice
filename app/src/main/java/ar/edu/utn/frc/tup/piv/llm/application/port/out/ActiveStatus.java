package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/** Estado de la cohorte que Cursos informa en la membresía. */
public final class ActiveStatus {

  private ActiveStatus() { }

  /** @param status estado informado de la membresía
   * @return true si es ACTIVE o ACTIVO */
  public static boolean of(String status) {
    return status != null
        && ("ACTIVE".equalsIgnoreCase(status) || "ACTIVO".equalsIgnoreCase(status));
  }

  /** Un docente también prepara una cohorte en borrador: la calibra antes de
   * activarla con IA. Solo una cohorte archivada (o sin estado) lo deja afuera.
   * @param status estado informado de la membresía
   * @return true si la cohorte está activa o en borrador */
  public static boolean forTeacher(String status) {
    return of(status) || "DRAFT".equalsIgnoreCase(status);
  }
}
