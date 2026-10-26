package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Adapts credential persistence operations for calibration. */
@Component
public final class CalibrationCredentialAdapter implements CalibrationCredentialPort {
  /** Provider credential persistence. */
  private final ProviderCredentialRepository credentials;

  /** Creates the credential adapter.
   * @param credentialsParam credential repository
   */
  public CalibrationCredentialAdapter(ProviderCredentialRepository credentialsParam) {
    this.credentials = credentialsParam;
  }

  @Override
  public Optional<CalibrationCredential> get(UUID credentialId) {
    return credentials.get(credentialId).map(value -> new CalibrationCredential(
        new CalibrationCredential.Identity(value.id(), value.providerKey(), value.displayName()),
        new CalibrationCredential.Secrets(value.encryptedSecrets(), value.nonce(), value.mask()),
        new CalibrationCredential.Status(value.configuration(), value.state(), value.createdAt())));
  }

  @Override
  public void recordUsage(UUID deploymentId, String operation, int inputTokens, int outputTokens) {
    credentials.recordUsage(deploymentId, operation, inputTokens, outputTokens);
  }

  @Override
  public void markVerifiedByCalibration(UUID deploymentId) {
    credentials.markVerifiedByCalibration(deploymentId);
  }

  @Override
  public boolean isPersonalKey(UUID deploymentId) {
    return credentials.isPersonalKeyDeployment(deploymentId);
  }

  @Override
  public void activate(UUID deploymentId) {
    credentials.activate(deploymentId);
  }

  @Override
  public void excludeFromCalibrationTarget(UUID deploymentId) {
    credentials.excludeFromCalibrationTarget(deploymentId);
  }
}
