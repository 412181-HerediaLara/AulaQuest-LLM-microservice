package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;

/** Persists fallback deployments and provider switch decisions. */
public interface FunctionFallbackPort {
  /** Returns fallback deployments in configured preference order.
   * @param function function whose fallback chain is requested
   * @return ordered deployment identifiers */
  List<UUID> findFallbackDeployments(ModelFunction function);

  /** Records a deployment transition and its operational reason.
   * @param function function whose deployment changed
   * @param direction transition direction
   * @param previousDeploymentId deployment before the transition
   * @param newDeploymentId deployment after the transition
   * @param reason operational reason for switching */
  void recordSwitch(ModelFunction function, String direction, UUID previousDeploymentId,
      UUID newDeploymentId, String reason);
}
