package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Pruebas para la verificación de conectividad de key personal con modelos estándar y Jev. */
class PersonalKeyProbeAdapterTest {

  private static final UUID CREDENTIAL_ID = UUID.randomUUID();
  private static final CallerIdentity ACTOR =
      new CallerIdentity("llm-service", UUID.randomUUID(), "req-1", "trace-1");

  private ProviderCredentialPort credentials;
  private ProviderInvocationGateway gateway;
  private PersonalKeyProbeAdapter adapter;
  private Credential activeCredential;
  private ProviderCredentialMaterial material;

  @BeforeEach
  void setUp() {
    credentials = mock(ProviderCredentialPort.class);
    gateway = mock(ProviderInvocationGateway.class);
    adapter = new PersonalKeyProbeAdapter(credentials, gateway);
    activeCredential = new Credential(
        new CredentialIdentity(CREDENTIAL_ID, "openrouter", "OpenRouter"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()));
    material = new ProviderCredentialMaterial("openrouter", Map.of(), Map.of());
  }

  @Test
  void probeWithJevModelAttachesFixedDecisionQuestion() {
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(activeCredential));
    when(gateway.material(activeCredential)).thenReturn(material);

    adapter.probe(CREDENTIAL_ID, "typesafe/jev-1.13", ACTOR);

    ArgumentCaptor<ProviderInvocation> captor = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).administrativeProbe(eq(activeCredential), captor.capture(), eq(ACTOR));

    ProviderInvocation invocation = captor.getValue();
    assertThat(invocation.modelId()).isEqualTo("typesafe/jev-1.13");
    assertThat(invocation.decision()).isNotNull();
    assertThat(invocation.decision().state()).isEqualTo("Hola, ¿cómo resuelvo un bucle for?");
    assertThat(invocation.decision().questionKey()).isEqualTo("probe");
    assertThat(invocation.decision().instructions()).isEqualTo("¿El mensaje es una consulta?");
    assertThat(invocation.decision().criteria())
        .containsEntry("yes", "Es una consulta")
        .containsEntry("no", "No es una consulta");
    assertThat(invocation.effectiveTimeout()).isEqualTo(Duration.ofSeconds(20));
  }

  @Test
  void probeWithNonJevModelDoesNotAttachDecisionQuestion() {
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(activeCredential));
    when(gateway.material(activeCredential)).thenReturn(material);

    adapter.probe(CREDENTIAL_ID, "openai/gpt-4o-mini", ACTOR);

    ArgumentCaptor<ProviderInvocation> captor = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).administrativeProbe(eq(activeCredential), captor.capture(), eq(ACTOR));

    ProviderInvocation invocation = captor.getValue();
    assertThat(invocation.modelId()).isEqualTo("openai/gpt-4o-mini");
    assertThat(invocation.decision()).isNull();
    assertThat(invocation.prompt()).isEqualTo("Respondé únicamente: conexión operativa.");
    assertThat(invocation.settings().policyVersion()).isEqualTo("personal-key-probe");
    assertThat(invocation.settings().maxOutputTokens()).isEqualTo(32);
    assertThat(invocation.effectiveTimeout()).isEqualTo(Duration.ofSeconds(20));
  }

  @Test
  void probeRequiresActiveCredential() {
    var inactiveCredential = new Credential(
        new CredentialIdentity(CREDENTIAL_ID, "openrouter", "OpenRouter"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "REVOKED", Instant.now()));
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(inactiveCredential));

    assertThatThrownBy(() -> adapter.probe(CREDENTIAL_ID, "typesafe/jev-1.13", ACTOR))
        .isInstanceOf(CodedException.class)
        .satisfies(ex -> {
          CodedException ce = (CodedException) ex;
          assertThat(ce.code()).isEqualTo(CatalogCodes.LLM_CREDENTIAL_NOT_ACTIVE);
        });
  }

  @Test
  void probeRedactsProviderExceptions() {
    when(credentials.get(CREDENTIAL_ID)).thenReturn(Optional.of(activeCredential));
    when(gateway.material(activeCredential)).thenReturn(material);
    doThrow(new RuntimeException("secret-api-key-leak"))
        .when(gateway).administrativeProbe(eq(activeCredential), any(), eq(ACTOR));

    assertThatThrownBy(() -> adapter.probe(CREDENTIAL_ID, "typesafe/jev-1.13", ACTOR))
        .isInstanceOf(RuntimeException.class);
  }
}
