package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;

/** Consulta cursos y activaciones para estimar el impacto de una política. */
public interface FunctionPolicyImpactPort {
  /**
   * @param organizationId organización
   * @return cantidad de cursos registrados de la organización
   */
  int courses(UUID organizationId);

  /** Cursos organizacionales sin excepción activa.
   * @param organizationId organización
   * @param function función
   * @return cursos sin excepción activa */
  default int courses(UUID organizationId, ModelFunction function) {
    return courses(organizationId);
  }

  /**
   * @param organizationId organización
   * @param function función
   * @return cursos de la organización con al menos una key personal habilitada
   *     para la función; 0 si la función no admite key personal
   */
  int coursesWithActiveKey(UUID organizationId, ModelFunction function);

  /**
   * @param organizationId organización
   * @param function función
   * @return activaciones de key personal habilitadas para la función en los
   *     cursos de la organización; 0 si la función no admite key personal
   */
  int activeKeys(UUID organizationId, ModelFunction function);

  /** Activaciones afectadas en un curso.
   * @param organizationId organización
   * @param function función
   * @param courseId cohorte
   * @return activaciones activas de la cohorte */
  default int activeKeys(UUID organizationId, ModelFunction function, UUID courseId) {
    return activeKeys(organizationId, function);
  }
}
