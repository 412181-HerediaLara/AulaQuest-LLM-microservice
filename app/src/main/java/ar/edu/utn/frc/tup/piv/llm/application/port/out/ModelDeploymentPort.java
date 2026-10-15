package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

/** Resolves model deployments required by application use cases. */
public interface ModelDeploymentPort {
  /** Looks up a deployment by its persistent identifier.
   * @param deploymentId identifier to resolve
   * @return deployment summary when it exists */
  Optional<ModelDeploymentSummary> byId(UUID deploymentId);

  /** Lists deployments enabled for model invocation.
   * @return enabled deployment summaries */
  List<ModelDeploymentSummary> listEnabledDeployments();

  /** ADR-027: modelos globales habilitados más los de las keys del curso.
   * @param courseCohortId curso de la llamada, o {@code null}
   * @return despliegues habilitados para ese curso */
  default List<ModelDeploymentSummary> listEnabledForCourse(UUID courseCohortId) {
    return listEnabledDeployments();
  }
}
