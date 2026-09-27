package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Credential;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LangChain4jModelAdapterTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final ModelInvocationRequest REQUEST =
      new ModelInvocationRequest(ModelFunction.TUTOR, "system", "user", TIMEOUT);

  private static Deployment deployment(UUID deploymentId, UUID credentialId, String state) {
    return new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "openai", "API", "gpt-4o-mini"),
        new DeploymentStatus(state, Instant.now(), null, null, Map.of()));
  }

  @Test
  void invokeUsesTheResolvedDeploymentAndCredential() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    when(deployments.forId(deploymentId))
        .thenReturn(Optional.of(deployment(deploymentId, credentialId, "ACTIVE")));
    when(deployments.get(credentialId))
        .thenReturn(
            Optional.of(
                new Credential(
        new CredentialIdentity(credentialId, "openai", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    when(gateway.invoke(any(), eq("gpt-4o-mini"), any(), any(), eq(TIMEOUT)))
        .thenReturn(new ProviderReply("respuesta", 5, 7, "fp"));
    var adapter = new LangChain4jModelAdapter(deployments, gateway);

    ModelInvocationResult result = adapter.invoke(invocation(deploymentId));

    assertThat(result.text()).isEqualTo("respuesta");
    assertThat(result.provider()).isEqualTo("openai");
    assertThat(result.model()).isEqualTo("gpt-4o-mini");
    org.mockito.Mockito.verify(gateway)
        .invoke(
            any(),
            eq("gpt-4o-mini"),
            argThat(prompt -> "system\n\nuser".equals(prompt)),
            any(),
            eq(TIMEOUT));
  }

  @Test
  void invokeRequiresTheDeploymentToBeAvailable() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    when(deployments.forId(deploymentId)).thenReturn(Optional.empty());
    var adapter = new LangChain4jModelAdapter(deployments, gateway);

    assertThatThrownBy(() -> adapter.invoke(invocation(deploymentId)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("deployment resuelto");
  }

  @Test
  void invokeRequiresAnActiveCredentialForTheDeployment() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    when(deployments.forId(deploymentId))
        .thenReturn(Optional.of(deployment(deploymentId, credentialId, "ACTIVE")));
    when(deployments.get(credentialId))
        .thenReturn(
            Optional.of(
                new Credential(
        new CredentialIdentity(credentialId, "openai", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "DISABLED", Instant.now()))));
    var adapter = new LangChain4jModelAdapter(deployments, gateway);

    assertThatThrownBy(() -> adapter.invoke(invocation(deploymentId)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no está activa");
  }

  @Test
  void exposesTheDeploymentSelectedIdentity() {
    var adapter =
        new LangChain4jModelAdapter(
            mock(ProviderCredentialRepository.class),
            mock(ProviderInvocationGateway.class));

    assertThat(adapter.provider()).isEqualTo("deployment-selected");
    assertThat(adapter.model()).isEqualTo("deployment-selected");
  }

  private static ResolvedModelInvocation invocation(UUID deploymentId) {
    return new ResolvedModelInvocation(
        REQUEST, new ModelDeploymentSummary(deploymentId, "openai", "gpt-4o-mini", "1", "ENABLED"));
  }
}
