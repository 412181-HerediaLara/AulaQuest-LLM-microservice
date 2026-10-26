package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import java.util.UUID;

/** Invokes calibration models and resolves their supported capabilities. */
public interface CalibrationProviderPort {
  /** Invokes a model for one deployment.
   * @param deploymentId deployment identifier
   * @param credential provider credential
   * @param invocation invocation request
   * @return provider response
   */
  CalibrationProviderReply invoke(
      UUID deploymentId,
      CalibrationCredential credential,
      CalibrationProviderInvocation invocation);

  /** Resolves model capabilities.
   * @param providerKey provider key
   * @param modelId model identifier
   * @return supported model capabilities
   */
  CalibrationModelCapabilities capabilitiesFor(String providerKey, String modelId);
}
