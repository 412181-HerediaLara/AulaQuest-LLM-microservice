package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia de excepciones completas de política por curso. */
public interface CourseFunctionPolicyPort {
  // Scheduled persistence command containing course, policy and pending change.
  record Schedule(UUID courseId, FunctionAvailabilityPolicy policy, PendingModeChange pending, boolean removal,
      int expectedVersion) { }

  // Removal command with course, owner, function, actor, reason and version.
  record Removal(UUID courseId, UUID organizationId, ModelFunction function, UUID actor, String reason,
      int expectedVersion) { }

  // Atomic due-change command: course, owner, function, expected version.
  record Apply(UUID courseId, UUID organizationId, ModelFunction function, int expectedVersion) { }

  /** Excepción activa del curso.
   * @param organizationId organización
   * @param courseId curso
   * @param function función
   * @return fila activa si existe */
  Optional<CourseFunctionPolicyException> find(UUID organizationId, UUID courseId, ModelFunction function);

  /** Fila activa o inactiva para permitir reactivación.
   * @param organizationId organización
   * @param courseId curso
   * @param function función
   * @return fila si existe */
  Optional<CourseFunctionPolicyException> findAny(UUID organizationId, UUID courseId, ModelFunction function);

  /** Lista excepciones activas por función.
   * @param organizationId organización
   * @param function función
   * @return filas activas */
  List<CourseFunctionPolicyException> findAll(UUID organizationId, ModelFunction function);

  /** Guarda o reactiva la excepción con control optimista.
   * @param courseId curso
   * @param policy política nueva
   * @param expectedVersion versión leída
   * @return excepción persistida */
  CourseFunctionPolicyException save(UUID courseId, FunctionAvailabilityPolicy policy, int expectedVersion);

  /** Programa el cambio.
   * @param schedule solicitud
   * @return excepción guardada */
  CourseFunctionPolicyException schedule(Schedule schedule);

  /** Baja lógica.
   * @param removal solicitud
   * @return fila inactiva */
  CourseFunctionPolicyException remove(Removal removal);

  /** Toma la fila vencida.
   * @param now instante límite
   * @return fila si existe */
  Optional<CourseFunctionPolicyException> lockNextDue(Instant now);

  /** Aplica el cambio vencido.
   * @param apply solicitud
   * @return estado aplicado */
  CourseFunctionPolicyException applyPending(Apply apply);
}
