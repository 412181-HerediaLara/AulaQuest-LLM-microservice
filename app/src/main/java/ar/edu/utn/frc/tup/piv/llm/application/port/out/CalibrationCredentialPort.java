package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import java.util.Optional;
import java.util.UUID;

/** Credential and usage operations required by calibration execution. */
public interface CalibrationCredentialPort {
  /** Loads a provider credential.
   * @param credentialId credential identifier
   * @return credential when present
   */
  Optional<CalibrationCredential> get(UUID credentialId);
  /** Records model invocation usage.
   * @param deploymentId deployment identifier
   * @param operation operation name
   * @param inputTokens input token count
   * @param outputTokens output token count
   */
  void recordUsage(UUID deploymentId, String operation, int inputTokens, int outputTokens);
  /** Marks the deployment as chat-verified when it was not, since a passed
   * institutional calibration already proves it answers.
   * @param deploymentId deployment identifier
   */
  void markVerifiedByCalibration(UUID deploymentId);
  /** @param deploymentId deployment identifier
   * @return whether it belongs to a teacher's personal key, which is never calibrated
   */
  default boolean isPersonalKey(UUID deploymentId) {
    return false;
  }
  /** Activates a deployment credential.
   * @param deploymentId deployment identifier
   */
  void activate(UUID deploymentId);
  /** Excludes a deployment from calibration targets.
   * @param deploymentId deployment identifier
   */
  void excludeFromCalibrationTarget(UUID deploymentId);
}
