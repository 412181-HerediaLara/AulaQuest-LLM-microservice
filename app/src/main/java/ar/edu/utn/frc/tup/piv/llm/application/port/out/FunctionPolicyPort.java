package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Política de disponibilidad por función y organización (M2). No hay baja
 * de filas: cancelar un cambio programado limpia sus campos pending.
 *
 * <p>Concurrencia optimista: cada escritura declara la versión leída (0 si
 * la fila no existía) y, si otro la cambió, lanza
 * {@code FunctionPolicyConflictException}.
 */
public interface FunctionPolicyPort {
  /**
   * @param organizationId organización
   * @param function función
   * @return la política guardada; vacío si rige el default
   */
  Optional<FunctionAvailabilityPolicy> find(
      UUID organizationId, ModelFunction function);

  /** Busca una excepción activa por curso; la ausencia hereda organización.
   * @param organizationId organización
   * @param courseId curso
   * @param function función
   * @return excepción activa, si existe */
  default Optional<FunctionAvailabilityPolicy> findCourse(
      UUID organizationId, UUID courseId, ModelFunction function) {
    return Optional.empty();
  }

  /** Resolves a course exception at the supplied time.
   * @param organizationId organization
   * @param courseId course
   * @param function function
   * @param now resolution time
   * @return effective course exception, if any */
  default Optional<FunctionAvailabilityPolicy> findCourseAt(
      UUID organizationId, UUID courseId, ModelFunction function, Instant now) {
    return findCourse(organizationId, courseId, function);
  }

  /** Cuenta excepciones activas de una función.
   * @param organizationId organización
   * @param function función
   * @return cantidad de cursos con excepción activa */
  default int countCourseExceptions(UUID organizationId, ModelFunction function) {
    return 0;
  }

  /**
   * @param organizationId organización
   * @return las políticas guardadas de la organización, por función
   */
  List<FunctionAvailabilityPolicy> findAll(UUID organizationId);

  /**
   * Guarda modo, respaldo y retención; inserta si la versión es 0. No toca
   * el cambio programado.
   *
   * @param policy política con la versión leída
   * @return la política guardada, con su versión nueva
   */
  FunctionAvailabilityPolicy save(FunctionAvailabilityPolicy policy);

  /** Programa un cambio; sin fila (versión 0) la crea con el default.
   * @param organizationId organización
   * @param function función
   * @param pending cambio a programar
   * @param expectedVersion versión leída
   * @return la política con el cambio programado */
  FunctionAvailabilityPolicy schedulePending(UUID organizationId,
      ModelFunction function, PendingModeChange pending, int expectedVersion);

  /** Limpia el cambio programado sin borrar la fila.
   * @param organizationId organización
   * @param function función
   * @param actor quién lo hace
   * @param expectedVersion versión leída
   * @return la política sin cambio programado */
  FunctionAvailabilityPolicy clearPending(UUID organizationId,
      ModelFunction function, UUID actor, int expectedVersion);

  /** Toma con candado una política con cambio vencido, de cualquier
   * organización, y salta las que otra instancia ya tiene tomada. Debe
   * llamarse dentro de una transacción: el candado dura hasta que termina.
   * @param now instante contra el que vence el cambio
   * @return la política vencida más antigua; vacío si no hay o están tomadas */
  Optional<FunctionAvailabilityPolicy> lockNextDue(Instant now);

  /** Aplica el cambio vencido y sube la versión, sin borrar la fila.
   * @param organizationId organización
   * @param function función
   * @param expectedVersion versión leída
   * @return la política con el modo nuevo y sin cambio programado */
  FunctionAvailabilityPolicy applyPending(UUID organizationId,
      ModelFunction function, int expectedVersion);
}
