package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.Optional;
import java.util.UUID;

/**
 * Puerto para resolver el único deployment evaluador activo y rechazar
 * explícitamente cualquier fallback para la función EVALUATOR (D-88).
 */
public interface EvaluatorDeploymentPort {

  /**
   * Resuelve el único deployment evaluador actualmente activo.
   *
   * @return deployment activo si existe
   */
  Optional<ModelDeploymentSummary> resolveActiveEvaluator();

  /**
   * Resuelve un despliegue por su identificador único.
   *
   * @param deploymentId id del despliegue
   * @return resumen del despliegue si existe
   */
  Optional<ModelDeploymentSummary> resolveDeployment(UUID deploymentId);

  /**
   * Intento de resolver un fallback para la función evaluadora (D-88).
   *
   * @param currentDeploymentId deployment evaluador actual
   * @return nunca retorna normalmente
   */
  default ModelDeploymentSummary resolveEvaluatorFallback(UUID currentDeploymentId) {
    throw new IllegalStateException("EVALUATOR_FALLBACK_FORBIDDEN");
  }
}
