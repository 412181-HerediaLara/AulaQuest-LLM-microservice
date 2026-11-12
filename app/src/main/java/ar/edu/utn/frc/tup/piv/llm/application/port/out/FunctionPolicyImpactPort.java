package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;

/**
 * Lo que este servicio sabe de los cursos de una organización para calcular
 * el impacto de cambiar el modo de una función. Solo conoce los cursos que ya
 * registró en {@code course_organizations} y sus activaciones de key personal.
 */
public interface FunctionPolicyImpactPort {
  /**
   * @param organizationId organización
   * @return cantidad de cursos registrados de la organización
   */
  int courses(UUID organizationId);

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
}
