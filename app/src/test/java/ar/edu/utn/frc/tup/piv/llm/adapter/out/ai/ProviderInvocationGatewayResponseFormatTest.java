package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El gateway entrega el formato al adapter por el mismo camino de siempre. */
class ProviderInvocationGatewayResponseFormatTest {
  private final ProviderRegistry registry = mock(ProviderRegistry.class);
  private final EncryptedSecretService secrets = mock(EncryptedSecretService.class);
  private final DeploymentVerificationPort observations = mock(DeploymentVerificationPort.class);
  private final AiProviderAdapter adapter = mock(AiProviderAdapter.class);
  private final Credential credential = new Credential(
      new CredentialIdentity(UUID.randomUUID(), "openai", "API"),
      new CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
      new CredentialStatus(Map.of("baseUrl", "x"), "ACTIVE", Instant.now()));
  private final ProviderInvocation invocation = new ProviderInvocation("gpt", "prompt",
      new InferenceSettings("v2", null, null, null, null, true, 32), Duration.ofSeconds(1));

  private ProviderInvocationGateway gateway() {
    when(registry.required("openai")).thenReturn(adapter);
    when(secrets.decrypt(credential.encryptedSecrets(), credential.nonce())).thenReturn("{}");
    return new ProviderInvocationGateway(registry, secrets, new ObjectMapper(), observations);
  }

  @Test
  void theFormatReachesTheAdapterAndTheObservationIsStillRecorded() {
    var format = new ResponseFormat("response", "{\"type\":\"object\"}");
    when(adapter.invoke(any(), any(), any(ResponseFormat.class)))
        .thenReturn(new ProviderReply("ok", 1, 1, "fp-live"));
    UUID deploymentId = UUID.randomUUID();

    var reply = gateway().invoke(deploymentId, credential, invocation, format);

    assertThat(reply.text()).isEqualTo("ok");
    verify(adapter).invoke(any(), any(), eq(format));
    verify(observations).recordObservation(deploymentId, "fp-live");
  }

  @Test
  void withoutAFormatTheAdapterIsCalledWithoutOne() {
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("ok", 1, 1, "fp"));

    gateway().invoke(UUID.randomUUID(), credential, invocation);

    verify(adapter).invoke(any(), any());
    verify(adapter, never()).invoke(any(), any(), any());
  }
}
