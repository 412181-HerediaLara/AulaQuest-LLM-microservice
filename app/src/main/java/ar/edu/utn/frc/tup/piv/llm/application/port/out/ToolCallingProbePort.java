package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Sends a minimal request with one trivial tool to a deployment. */
public interface ToolCallingProbePort {
  /** @param verified whether the reply carried a valid structured call to the
   *     probe tool
   * @param reason why not ({@code NO_TOOL_CALL}, {@code WRONG_TOOL} or
   *     {@code INVALID_ARGUMENTS}), or {@code null} when it did */
  record Outcome(boolean verified, String reason) { }

  /** @param deploymentId deployment to probe
   * @return the outcome, or empty when the deployment does not exist, belongs to
   *     another organization or has no active credential */
  Optional<Outcome> probe(UUID deploymentId);
}
