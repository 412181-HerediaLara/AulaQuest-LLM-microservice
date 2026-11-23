package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/** Whether a deployment is known to answer with structured tool calls. */
public interface ToolCallingVerificationPort {
  /** @param deploymentIds deployments to check
   * @return those that never passed the tool-calling probe, or whose
   *     configuration changed since, including ids that do not exist */
  Set<UUID> unverified(Collection<UUID> deploymentIds);

  /** Records that the deployment returned a valid tool call.
   * @param deploymentId verified deployment */
  void markVerified(UUID deploymentId);
}
