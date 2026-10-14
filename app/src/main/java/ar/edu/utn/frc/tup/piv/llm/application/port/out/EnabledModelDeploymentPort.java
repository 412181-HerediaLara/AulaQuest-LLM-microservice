package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.util.List;

/** Lista los despliegues de modelos habilitados. */
public interface EnabledModelDeploymentPort {
  /** Lists model deployments available for assignment.
   * @return enabled deployment summaries */
  List<ModelDeploymentSummary> listEnabledDeployments();
}
