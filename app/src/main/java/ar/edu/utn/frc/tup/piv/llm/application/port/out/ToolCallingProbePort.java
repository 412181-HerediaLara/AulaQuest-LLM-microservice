package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Sends a minimal request with one trivial tool to a deployment. */
public interface ToolCallingProbePort {
  /** @param verified whether the reply had a valid call to the probe tool
   * @param reason NO_TOOL_CALL, WRONG_TOOL, INVALID_ARGUMENTS, CONFIG_CHANGED
   *     or null when verified
   * @param fingerprint configuration read before the call, or null */
  record Outcome(boolean verified, String reason, String fingerprint) {
    /** Outcome that carries no fingerprint (a failed probe).
     * @param verifiedParam whether the probe verified the deployment
     * @param reasonParam why not, or null */
    public Outcome(boolean verifiedParam, String reasonParam) {
      this(verifiedParam, reasonParam, null);
    }
  }

  /** @param deploymentId deployment to probe
   * @return the outcome, or empty when the deployment does not exist, belongs to
   *     another organization or has no active credential */
  Optional<Outcome> probe(UUID deploymentId);
}
