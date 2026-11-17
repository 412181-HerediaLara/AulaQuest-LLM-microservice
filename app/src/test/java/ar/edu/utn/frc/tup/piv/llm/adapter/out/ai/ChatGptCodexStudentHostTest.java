package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La cuenta de ChatGPT del alumno sale solo a la URL https de Codex, con su host en la lista permitida. */
class ChatGptCodexStudentHostTest {
  private static final String CODEX = "chatgpt-codex";
  private static final String CODEX_URL = "https://chatgpt.com/backend-api/codex";

  private final ProviderRegistry registry = mock(ProviderRegistry.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final AiProviderAdapter adapter = mock(AiProviderAdapter.class);

  private ProviderInvocationGateway gateway() {
    when(registry.required(CODEX)).thenReturn(adapter);
    when(secrets.resolve(any())).thenReturn(Map.of("accessToken", "synthetic-private"));
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("ok", 1, 1, null));
    return new ProviderInvocationGateway(registry, secrets, null, null, null, null);
  }

  private static ProviderReply call(ProviderInvocationGateway gateway, Map<String, String> configuration) {
    return gateway.invoke(UUID.randomUUID(), credential(configuration),
        new ProviderInvocation("gpt-5.6-luna", "p", null, Duration.ofSeconds(1)));
  }

  @Test
  void theCodexUrlOfTheCatalogIsInvokedByDefault() {
    assertThat(call(gateway(), Map.of("baseUrl", CODEX_URL, "originator", "tpi-llm")).text()).isEqualTo("ok");
  }

  @Test
  void anotherHostPlainHttpOrAMissingUrlIsNotInvoked() {
    var gateway = gateway();
    gateway.setStudentHosts("chatgpt.com");
    for (Map<String, String> configuration : new Map[] {
        Map.of("baseUrl", "https://evil.example.com/backend-api/codex"),
        Map.of("baseUrl", "http://chatgpt.com/backend-api/codex"),
        Map.of("baseUrl", "not a url"),
        Map.of("baseUrl", "https:///no-host"),
        Map.of()}) {
      assertThatThrownBy(() -> call(gateway, configuration)).isInstanceOf(ProviderException.class)
          .extracting(failure -> ((ProviderException) failure).code()).isEqualTo("STUDENT_ENDPOINT_NOT_ALLOWED");
    }
    verify(adapter, never()).invoke(any(), any());
  }

  @Test
  void theAllowlistStillDecidesWhetherChatGptCanBeReached() {
    var gateway = gateway();
    gateway.setStudentHosts("api.openai.com");

    assertThatThrownBy(() -> call(gateway, Map.of("baseUrl", CODEX_URL))).isInstanceOf(ProviderException.class);
    verify(adapter, never()).invoke(any(), any());
  }

  private static Credential credential(Map<String, String> configuration) {
    return new Credential(new CredentialIdentity(UUID.randomUUID(), CODEX, "ChatGPT", null, "STUDENT"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new CredentialStatus(configuration, "ACTIVE", Instant.now()));
  }
}
