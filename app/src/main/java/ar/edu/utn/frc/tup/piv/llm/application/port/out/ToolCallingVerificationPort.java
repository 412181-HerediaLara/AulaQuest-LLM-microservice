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

  /** @param deploymentId deployment to fingerprint
   * @return fingerprint of its current configuration, or null if it is gone */
  String fingerprint(UUID deploymentId);

  /** Records that the deployment returned a valid tool call, only if its
   * configuration still has the fingerprint that was probed.
   * @param deploymentId verified deployment
   * @param fingerprint fingerprint of the configuration the probe used
   * @return false when the configuration changed meanwhile: nothing sealed */
  boolean markVerified(UUID deploymentId, String fingerprint);
}
