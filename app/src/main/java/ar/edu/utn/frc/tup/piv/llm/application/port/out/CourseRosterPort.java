package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Boundary owned by courses-service: el rol de todos los participantes de una
 * cohorte en una sola lectura, en lugar de una consulta de membresía por usuario. */
public interface CourseRosterPort {
  /** Lista los participantes de la cohorte en Cursos; 503 si Cursos falla.
   * @param courseCohortId cohorte a consultar
   * @param caller identidad del llamador, para propagar trazabilidad
   * @return rol de cada usuario según Cursos; vacío si la cohorte no está activa */
  Map<UUID, String> rolesOf(UUID courseCohortId, CallerIdentity caller);

  /** @param course cohorte autorizada
   * @param caller identidad para trazabilidad
   * @return roles para un informe que requiere el padrón completo */
  default Map<UUID, String> reportRoles(UUID course, CallerIdentity caller) {
    return rolesOf(course, caller);
  }

  /** @param course cohorte autorizada
   * @param caller identidad para trazabilidad
   * @return roles y nombres capturados en la misma lectura */
  default ReportDirectory reportDirectory(UUID course, CallerIdentity caller) {
    return new ReportDirectory(reportRoles(course, caller), Map.of());
  }

  /** @param roles roles del padrón por usuario
   * @param names nombres disponibles durante la consulta */
  record ReportDirectory(Map<UUID, String> roles, Map<UUID, String> names) { }

  /** @param course cohorte autorizada
   * @param caller identidad para trazabilidad
   * @return etiqueta de cohorte, vacía cuando no está disponible */
  default String courseName(UUID course, CallerIdentity caller) {
    return "";
  }

  /** @param course cohorte autorizada
   * @param caller identidad para trazabilidad
   * @return estudiantes del padrón, con datos temporales de orden y búsqueda */
  default Map<UUID, Student> students(UUID course, CallerIdentity caller) {
    return Map.of();
  }

  /** @param name nombre resuelto por Cursos
   * @param active matrícula vigente de alumno en una cohorte activa */
  record Student(String name, boolean active) { }

  // Sin implementación no pertenece a ningún grupo: una sección restringida
  // por grupo le queda cerrada.
  /** Grupos del usuario en la cohorte, de la misma lectura de participantes.
   * @param courseCohortId cohorte a consultar
   * @param userId usuario
   * @param caller identidad del llamador, para propagar trazabilidad
   * @return ids de sus grupos; vacío si no tiene o no es participante */
  default Set<UUID> groupsOf(UUID courseCohortId, UUID userId, CallerIdentity caller) {
    return Set.of();
  }
}
