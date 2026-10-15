package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Optional;
import java.util.UUID;

/**
 * Resuelve el deployment habilitado para una función NO evaluadora
 * (admite fallback y recovery) (D-89, D-90, D-91).
 */
public interface FunctionProviderPort {

  /**
   * Resuelve el despliegue principal asignado a una función.
   *
   * @param function función de IA consultada
   * @return resumen del despliegue si existe
   */
  Optional<ModelDeploymentSummary> resolvePrimaryDeployment(ModelFunction function);

  /**
   * Resuelve un despliegue por su identificador único.
   *
   * @param deploymentId id del despliegue
   * @return resumen del despliegue si existe
   */
  Optional<ModelDeploymentSummary> resolveDeployment(UUID deploymentId);

  /**
   * Comprueba si el despliegue se encuentra disponible y con capacidad operativa.
   *
   * @param deploymentId id del despliegue
   * @return {@code true} si el despliegue está habilitado y saludable
   */
  boolean isAvailable(UUID deploymentId);
}
