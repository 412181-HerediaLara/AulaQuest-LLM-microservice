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
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La key de un alumno solo sale por https al host del despliegue del ADMIN, que tiene que resolver a IP públicas. */
class ProviderInvocationGatewayStudentHostTest {
  private static final String OPENAI = "openai-compatible";
  private static final String FIXED_URL = "https://api.openai.com/v1";

  private final ProviderRegistry registry = mock(ProviderRegistry.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final AiProviderAdapter adapter = mock(AiProviderAdapter.class);
  private final ProviderInvocationGateway gateway = new ProviderInvocationGateway(registry, secrets, null, null,
      null, null);

  private ProviderReply call(Credential credential) {
    when(registry.required(credential.providerKey())).thenReturn(adapter);
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic-private"));
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("ok", 1, 1, null));
    return gateway.invoke(UUID.randomUUID(), credential,
        new ProviderInvocation("m", "p", null, Duration.ofSeconds(1)));
  }

  private void assertRefused(Credential credential) {
    assertThatThrownBy(() -> call(credential)).isInstanceOf(ProviderException.class)
        .extracting(failure -> ((ProviderException) failure).code()).isEqualTo("STUDENT_ENDPOINT_NOT_ALLOWED");
    verify(adapter, never()).invoke(any(), any());
  }

  @Test
  void theEndpointOfEveryAdapterTheAdminDeployedIsInvoked() {
    assertThat(call(credential(OPENAI, Map.of("baseUrl", FIXED_URL))).text()).isEqualTo("ok");
    assertThat(call(credential(OPENAI, Map.of("baseUrl", "https://api.groq.com/openai/v1"))).text()).isEqualTo("ok");
    assertThat(call(credential("gemini", Map.of())).text()).isEqualTo("ok");
    assertThat(call(credential("anthropic", Map.of())).text()).isEqualTo("ok");
  }

  @Test
  void aStudentCredentialWithAnUnsafeOrUnexpectedConfigurationIsNotInvoked() {
    assertRefused(credential(OPENAI, Map.of("baseUrl", "http://api.openai.com/v1")));
    assertRefused(credential(OPENAI, Map.of()));
    assertRefused(credential(OPENAI, Map.of("baseUrl", FIXED_URL, "organization", "other")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://user:pass@api.groq.com/v1")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://api.groq.com/v1?x=1")));
    assertRefused(credential("gemini", Map.of("baseUrl", "https://evil.example.com")));
    assertRefused(credential("onnx-local", Map.of()));
  }

  @Test
  void aStudentCredentialMayCarryTheSessionHeaderTheAdminDeclared() {
    String opencode = "https://opencode.ai/inference/go/openai/v1";
    assertThat(call(credential(OPENAI, Map.of("baseUrl", opencode, "sessionHeader", "x-opencode-session"))).text())
        .isEqualTo("ok");
  }

  @Test
  void aStudentCredentialWithAnythingElseBesideTheSessionHeaderIsNotInvoked() {
    String opencode = "https://opencode.ai/inference/go/openai/v1";
    assertRefused(credential(OPENAI,
        Map.of("baseUrl", opencode, "sessionHeader", "x-opencode-session", "organization", "other")));
    assertRefused(credential(OPENAI, Map.of("sessionHeader", "x-opencode-session")));
  }

  @Test
  void loopbackPrivateLinkLocalAndMetadataDestinationsAreNeverReached() {
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://localhost/v1")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://127.0.0.1/v1")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://10.1.2.3/v1")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://192.168.0.10/v1")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://169.254.169.254/latest")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://[::1]/v1")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://2130706433/v1")));
    assertRefused(credential(OPENAI, Map.of("baseUrl", "https://metadata.internal/v1")));
  }

  @Test
  void aHostThatResolvesToANonPublicAddressIsRefusedEvenWithAPublicLookingName() throws Exception {
    var rebinding = new ProviderInvocationGateway(registry, secrets, null, null, null, null,
        new StudentEndpointPolicy("", false, host -> new InetAddress[] {
            InetAddress.getByAddress(new byte[] {8, 8, 8, 8}), InetAddress.getByAddress(new byte[] {10, 0, 0, 5})}));
    var onlyPublic = new ProviderInvocationGateway(registry, secrets, null, null, null, null,
        new StudentEndpointPolicy("", false, host -> new InetAddress[] {
            InetAddress.getByAddress(new byte[] {8, 8, 8, 8})}));
    when(registry.required(OPENAI)).thenReturn(adapter);
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic-private"));
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("ok", 1, 1, null));
    var invocation = new ProviderInvocation("m", "p", null, Duration.ofSeconds(1));
    var student = credential(OPENAI, Map.of("baseUrl", "https://api.groq.com/openai/v1"));

    assertThatThrownBy(() -> rebinding.invoke(UUID.randomUUID(), student, invocation))
        .isInstanceOf(ProviderException.class);
    verify(adapter, never()).invoke(any(), any());
    assertThat(onlyPublic.invoke(UUID.randomUUID(), student, invocation).text()).isEqualTo("ok");
  }

  @Test
  void plainHttpAndInternalDestinationsAreOnlyAdmittedUnderTheExplicitDevelopmentProperty() {
    var dev = new ProviderInvocationGateway(registry, secrets, null, null, null, null,
        new StudentEndpointPolicy("", true, host -> new InetAddress[0]));
    when(registry.required(OPENAI)).thenReturn(adapter);
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic-private"));
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("ok", 1, 1, null));

    assertThat(dev.invoke(UUID.randomUUID(), credential(OPENAI, Map.of("baseUrl", "http://localhost:8089/v1")),
        new ProviderInvocation("m", "p", null, Duration.ofSeconds(1))).text()).isEqualTo("ok");
  }

  @Test
  void aHostOutsideTheAllowlistIsNotReached() {
    var restricted = new ProviderInvocationGateway(registry, secrets, null, null, null, null);
    restricted.setStudentHosts("generativelanguage.googleapis.com");

    assertThatThrownBy(() -> restricted.invoke(UUID.randomUUID(), credential(OPENAI, Map.of("baseUrl", FIXED_URL)),
        new ProviderInvocation("m", "p", null, Duration.ofSeconds(1))))
        .isInstanceOf(ProviderException.class);
    verify(registry, never()).required(any());
  }

  @Test
  void anEmptyAllowlistAddsNoRestrictionAndCaseDoesNotMatter() {
    var none = new ProviderInvocationGateway(registry, secrets, null, null, null, null);
    none.setStudentHosts(" ");
    when(registry.required("gemini")).thenReturn(adapter);
    when(registry.required(OPENAI)).thenReturn(adapter);
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic-private"));
    when(adapter.invoke(any(), any())).thenReturn(new ProviderReply("ok", 1, 1, null));
    assertThat(none.invoke(UUID.randomUUID(), credential("gemini", Map.of()),
        new ProviderInvocation("m", "p", null, Duration.ofSeconds(1))).text()).isEqualTo("ok");

    var upper = new ProviderInvocationGateway(registry, secrets, null, null, null, null);
    upper.setStudentHosts(" API.OPENAI.COM ,");
    assertThat(upper.invoke(UUID.randomUUID(), credential(OPENAI, Map.of("baseUrl", FIXED_URL)),
        new ProviderInvocation("m", "p", null, Duration.ofSeconds(1))).text()).isEqualTo("ok");
    assertThatThrownBy(() -> upper.invoke(UUID.randomUUID(),
        credential(OPENAI, Map.of("baseUrl", "https://api.groq.com/openai/v1")),
        new ProviderInvocation("m", "p", null, Duration.ofSeconds(1)))).isInstanceOf(ProviderException.class);
    upper.setStudentHosts(null);
    assertThat(upper.invoke(UUID.randomUUID(), credential(OPENAI, Map.of("baseUrl", FIXED_URL)),
        new ProviderInvocation("m", "p", null, Duration.ofSeconds(1))).text()).isEqualTo("ok");
  }

  @Test
  void theEndpointRuleDoesNotApplyToOtherScopes() {
    var other = new Credential(new CredentialIdentity(UUID.randomUUID(), OPENAI, "API", null),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new CredentialStatus(Map.of("baseUrl", "https://proxy.internal/v1"), "ACTIVE", Instant.now()));

    assertThat(call(other).text()).isEqualTo("ok");
  }

  private static Credential credential(String protocol, Map<String, String> configuration) {
    return new Credential(new CredentialIdentity(UUID.randomUUID(), protocol, "API", null, "STUDENT"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "mask"),
        new CredentialStatus(configuration, "ACTIVE", Instant.now()));
  }
}
