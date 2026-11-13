package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Toda llamada con la key de un alumno pide al proveedor que no guarde el intercambio; las demás no. */
class ProviderInvocationGatewayStorageTest {
  private final ProviderRegistry registry = mock(ProviderRegistry.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final AiProviderAdapter adapter = mock(AiProviderAdapter.class);
  private final ProviderInvocationGateway gateway = new ProviderInvocationGateway(registry, secrets, null, null,
      null, null);

  private ProviderInvocation sent(Credential credential) {
    when(registry.required(credential.providerKey())).thenReturn(adapter);
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic-private"));
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("ok", 1, 1, null));
    var settings = new InferenceSettings("runtime-v2", null, null, null, null, false, 64);
    gateway.invoke(UUID.randomUUID(), credential, new ProviderInvocation("m", "p", settings, Duration.ofSeconds(1)));
    var captured = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(adapter).invoke(any(), captured.capture());
    return captured.getValue();
  }

  @Test
  void aStudentCredentialForbidsProviderStorage() {
    assertThat(sent(credential("STUDENT")).forbidProviderStorage()).isTrue();
  }

  @Test
  void anyOtherCredentialLeavesTheRequestAsItWas() {
    assertThat(sent(credential(null)).forbidProviderStorage()).isFalse();
  }

  @Test
  void theMarkKeepsEveryOtherFieldOfTheInvocation() {
    var original = new ProviderInvocation("m", "p", null, Duration.ofSeconds(1)).withSessionId("s")
        .withPromptCacheKey("k");

    var marked = original.withoutProviderStorage();

    assertThat(marked.forbidProviderStorage()).isTrue();
    assertThat(marked).usingRecursiveComparison().ignoringFields("forbidProviderStorage").isEqualTo(original);
    assertThat(original.forbidProviderStorage()).isFalse();
  }

  private static Credential credential(String scope) {
    return new Credential(new CredentialIdentity(UUID.randomUUID(), "openai-compatible", "API", null, scope),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new CredentialStatus(Map.of("baseUrl", "https://api.openai.com/v1"), "ACTIVE", Instant.now()));
  }
}
