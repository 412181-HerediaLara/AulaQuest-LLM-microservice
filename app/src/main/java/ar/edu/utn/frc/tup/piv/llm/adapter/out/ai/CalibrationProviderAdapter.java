package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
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

  /** Creates the provider adapter.
   * @param gatewayParam provider invocation gateway
   * @param registryParam provider registry
   */
  public CalibrationProviderAdapter(ProviderInvocationGateway gatewayParam,
      ProviderRegistry registryParam) {
    this.gateway = gatewayParam;
    this.registry = registryParam;
  }

  @Override
  public CalibrationProviderReply invoke(UUID deploymentId,
      ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential credential,
      CalibrationProviderInvocation invocation) {
    var persistenceCredential = new ProviderCredentialRepository.Credential(
        new ProviderCredentialRepository.CredentialIdentity(
            credential.identity().id(), credential.identity().providerKey(), credential.identity().displayName()),
        new ProviderCredentialRepository.CredentialSecrets(
            credential.secrets().encryptedSecrets(), credential.secrets().nonce(), credential.secrets().mask()),
        new ProviderCredentialRepository.CredentialStatus(
            credential.status().configuration(), credential.status().state(), credential.status().createdAt()));
    var reply = gateway.invoke(deploymentId, persistenceCredential,
        new ProviderInvocation(invocation.modelId(), invocation.prompt(), invocation.settings(),
            invocation.timeout()));
    return new CalibrationProviderReply(
        reply.text(), reply.inputTokens(), reply.outputTokens(), reply.providerFingerprint());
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
