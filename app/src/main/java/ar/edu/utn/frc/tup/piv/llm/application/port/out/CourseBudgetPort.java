package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.CoursePool;
import ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Bolsa por curso y asignaciones por alumno. Solo se agregan filas. */
public interface CourseBudgetPort {

  /** Toma el lock del curso hasta el fin de la transaccion en curso.
   * @param courseCohortId curso-cohorte */
  void lockCourse(UUID courseCohortId);

  /** @param courseCohortId curso-cohorte
   * @return el total vigente, o vacio si nunca se fijo */
  Optional<CourseBudgetEntry> latestBudget(UUID courseCohortId);

  /** Read under the cohort lock before changing the legacy absolute total.
   * @param courseCohortId cohort
   * @return whether independent funding requires the contribution command */
  default boolean requiresContributionCommand(UUID courseCohortId) {
    return false;
  }

  /** @param courseCohortId curso-cohorte
   * @param version version nueva, una mas que la vigente
   * @param totalUsd nuevo total del curso
   * @param reason motivo declarado
   * @param actor administrador que lo fija, con su request id y traceparent
   * @return el id de la fila guardada */
  UUID appendBudget(
      UUID courseCohortId, int version, BigDecimal totalUsd, String reason, CallerIdentity actor);

  /** @param courseCohortId curso-cohorte
   * @return el total vigente asignado a cada alumno que tiene alguno */
  Map<UUID, BigDecimal> latestAllocations(UUID courseCohortId);

  /** Evidencia de destino para replays históricos sin cohorte en su fingerprint.
   * @param author actor del reparto
   * @param key clave original
   * @return cohortes persistidas; vacío nunca autoriza un replay histórico */
  default Set<UUID> allocationCourses(UUID author, UUID key) {
    return Set.of();
  }

  /** @param source origen: PROFESSOR_ASSIGNMENT o ADMIN_POOL
   * @param allocations asignaciones a agregar, una por alumno */
  void appendAllocations(String source, List<NewAllocation> allocations);

  /** @param courseCohortIds cursos de los que se quiere la bolsa
   * @return total fijado y suma asignada de cada curso; cero si no tiene */
  Map<UUID, CoursePool> poolsOf(Collection<UUID> courseCohortIds);
}
