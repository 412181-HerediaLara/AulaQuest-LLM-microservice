package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import org.springframework.stereotype.Component;
import java.util.UUID;

/** Adapts the internal provider gateway and registry for calibration. */
@Component
public final class CalibrationProviderAdapter implements CalibrationProviderPort {
  /** Gateway for provider invocations. */
  private final ProviderInvocationGateway gateway;
  /** Registry for provider model capabilities. */
  private final ProviderRegistry registry;
  /** Stored credentials, with where their secret lives (Vault or local). */
  private final ProviderCredentialPort credentials;

  /** Creates the provider adapter.
   * @param gatewayParam provider invocation gateway
   * @param registryParam provider registry
   * @param credentialsParam stored credentials
   */
  public CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam,
      ProviderRegistry registryParam, ProviderCredentialPort credentialsParam) {
    this.gateway = gatewayParam;
    this.registry = registryParam;
    this.credentials = credentialsParam;
  }

  @Override
  public CalibrationProviderReply invoke(UUID deploymentId,
      ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential credential,
      CalibrationProviderInvocation invocation) {
    // The stored credential knows where its secret lives. Rebuilding it from
    // the calibration copy lost the Vault reference, and since every key moved
    // to the Vault (ADR-027) each run failed with INVALID_CREDENTIAL before
    // reaching the provider.
    var persistenceCredential = credentials.get(credential.identity().id())
        .orElseGet(() -> rebuilt(credential));
    var reply = gateway.invoke(deploymentId, persistenceCredential,
        new ProviderInvocation(invocation.modelId(), invocation.prompt(), invocation.settings(),
            invocation.timeout()));
    return new CalibrationProviderReply(
        reply.text(), reply.inputTokens(), reply.outputTokens(), reply.providerFingerprint());
  }

  private static ProviderCredentialPort.Credential rebuilt(
      ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential credential) {
    return new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(
            credential.identity().id(), credential.identity().providerKey(), credential.identity().displayName()),
        new ProviderCredentialPort.CredentialSecrets(
            credential.secrets().encryptedSecrets(), credential.secrets().nonce(), credential.secrets().mask()),
        new ProviderCredentialPort.CredentialStatus(
            credential.status().configuration(), credential.status().state(), credential.status().createdAt()));
  }

  @Override
  public CalibrationModelCapabilities capabilitiesFor(String providerKey, String modelId) {
    var capabilities = registry.required(providerKey).capabilitiesFor(modelId);
    return new CalibrationModelCapabilities(
        new CalibrationModelCapabilities.Inference(capabilities.seed(), capabilities.temperature(),
            capabilities.topP(), capabilities.topK()),
        new CalibrationModelCapabilities.Features(capabilities.modelDiscovery(), capabilities.streaming(),
            capabilities.structuredJson(), capabilities.providerFingerprint()));
  }
}
