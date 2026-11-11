package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The code agent resolves its deployment like the Tutor and keeps native roles. */
class LangChain4jModelAdapterCodeAgentTest {
  @Test
  void aCodeAgentCallWithoutAConversationUsesTheRuntimeDeploymentAndSystemUserRoles() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    var deployment = new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "anthropic", "API", "claude"),
        new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()));
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, "anthropic", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("hi", 5, 7, "fp"));
    var adapter = new LangChain4jModelAdapter(deployments, gateway, 2048, 1536, 8192);
    var request = new ModelInvocationRequest(ModelFunction.CODE_AGENT, "rules", "question", Duration.ofSeconds(5));

    adapter.invoke(new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "anthropic", "claude", "1", "ENABLED")));

    ArgumentCaptor<ProviderInvocation> sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), sent.capture());
    assertThat(sent.getValue().messages()).extracting(ChatMessage::role)
        .containsExactly(ChatMessage.Role.SYSTEM, ChatMessage.Role.USER);
    verify(deployments, never()).forId(deploymentId);
  }
}
