package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.StoredCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** ADR-027 §5: validar, guardar la key en el Vault, después la fila; si la fila falla, compensar. */
class ProviderCredentialServiceTest {
  private static final ProviderDescriptor GROQ =
      new ProviderDescriptor(
          "openai-compatible", "OpenAI compatible", "1",
          List.of(
              new CredentialField("baseUrl", "URL base", false, true, null),
              new CredentialField("apiKey", "API key", true, true, null)),
          new ProviderCapabilities(true, true, true, false, false, false, false, false, false));

  private final ProviderCredentialRepository repository = mock(ProviderCredentialRepository.class);
  private final ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository admin =
      mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository.class);
  private final ProviderSecretStorePort secrets = mock(ProviderSecretStorePort.class);
  private final ProviderRegistry registry = mock(ProviderRegistry.class);
  private final AiProviderAdapter adapter = mock(AiProviderAdapter.class);
  private final UUID actor = UUID.randomUUID();
  private final CallerIdentity who = ProviderAdminAuditTrails.admin(actor);
  private final UUID organization = UUID.randomUUID();
  private final ProviderAdminAuditPort audit = mock(ProviderAdminAuditPort.class);
  private final ProviderAdminEventPort events = mock(ProviderAdminEventPort.class);
  private final ProviderAdminAuditTrail trail = ProviderAdminAuditTrails.recording(audit, events, repository);
  private ProviderCredentialService service;

  @BeforeEach
  void setUp() {
    when(registry.required("openai-compatible")).thenReturn(adapter);
    when(adapter.descriptor()).thenReturn(GROQ);
    when(repository.create(any(StoredCredential.class), any()))
        .thenAnswer(call -> ProviderAdminAuditTrails.saved(call.getArgument(0), organization));
    service = new ProviderCredentialService(repository, admin, secrets, registry, trail);
  }

  private static ProviderCredentialService.NewCredentialCommand groq(UUID course) {
    return new ProviderCredentialService.NewCredentialCommand(
        "openai-compatible", "  Groq  ", Map.of("baseUrl", "https://api.groq.com/openai/v1"),
        Map.of("apiKey", "gsk_abcdefghij1234a91F"), course);
  }

  @Test
  void storesTheKeyFirstAndTheRowKeepsOnlyTheReferenceAndTheMask() {
    var written = new VaultSecret("tpi/g03/llm-providers/global/x", 1);
    when(secrets.store(any(), any())).thenReturn(written);

    service.create(groq(null), who);

    var row = ArgumentCaptor.forClass(StoredCredential.class);
    verify(repository).create(row.capture(), eq(actor));
    assertThat(row.getValue().secret()).isEqualTo(written);
    assertThat(row.getValue().mask()).isEqualTo("gsk_••••a91F");
    assertThat(row.getValue().name()).isEqualTo("Groq");
    assertThat(row.getValue().courseCohortId()).isNull();
    verify(secrets).store(new ProviderSecretStorePort.SecretSlot(row.getValue().id(), null),
        Map.of("apiKey", "gsk_abcdefghij1234a91F"));
  }

  @Test
  void aCourseCredentialKeepsItsCourse() {
    UUID course = UUID.randomUUID();
    when(secrets.store(any(), any())).thenReturn(new VaultSecret("p", 1));

    service.create(groq(course), who);

    var row = ArgumentCaptor.forClass(StoredCredential.class);
    verify(repository).create(row.capture(), eq(actor));
    assertThat(row.getValue().courseCohortId()).isEqualTo(course);
  }

  @Test
  void aNewKeyIsStoredUnderTheOrganizationOfTheRequest() {
    UUID organization = UUID.randomUUID();
    when(repository.organizationForNewSecret()).thenReturn(java.util.Optional.of(organization));
    when(secrets.store(any(), any())).thenReturn(new VaultSecret("p", 1));

    service.create(groq(null), who);

    var slot = ArgumentCaptor.forClass(ProviderSecretStorePort.SecretSlot.class);
    verify(secrets).store(slot.capture(), any());
    assertThat(slot.getValue().organizationId()).isEqualTo(organization);
    assertThat(slot.getValue().current()).isNull();
  }

  @Test
  void anInvalidCredentialWritesNothing() {
    doThrow(new ProviderException("INVALID_CREDENTIAL", "apiKey es obligatoria", null)).when(adapter).validate(any());

    assertThatThrownBy(() -> service.create(groq(null), who)).isInstanceOf(ProviderException.class);
    verify(secrets, never()).store(any(), any());
    verify(repository, never()).create(any(StoredCredential.class), any());
  }

  @Test
  void theKeyIsTestedWithTheProviderBeforeSavingIt() {
    when(secrets.store(any(), any())).thenReturn(new VaultSecret("p", 1));

    service.create(groq(null), who);

    var order = org.mockito.Mockito.inOrder(adapter, secrets, repository);
    order.verify(adapter).validate(any());
    order.verify(adapter).discoverModels(new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial(
        "openai-compatible", Map.of("baseUrl", "https://api.groq.com/openai/v1"),
        Map.of("apiKey", "gsk_abcdefghij1234a91F")));
    order.verify(secrets).store(any(), any());
    order.verify(repository).create(any(StoredCredential.class), eq(actor));
  }

  @Test
  void aKeyTheProviderRejectsIsNotSaved() {
    // HU 10087: antes una key inventada quedaba "activa"; ahora el alta la prueba igual que la rotación.
    when(adapter.discoverModels(any()))
        .thenThrow(new ProviderException("PROVIDER_HTTP_401", "El proveedor respondió HTTP 401", null));

    assertThatThrownBy(() -> service.create(groq(null), who))
        .isInstanceOfSatisfying(ProviderException.class, e -> assertThat(e.code()).isEqualTo("PROVIDER_HTTP_401"));
    verify(secrets, never()).store(any(), any());
    verify(repository, never()).create(any(StoredCredential.class), any());
  }

  @Test
  void ifTheRowFailsTheKeyAlreadyWrittenIsDeleted() {
    var written = new VaultSecret("p", 1);
    when(secrets.store(any(), any())).thenReturn(written);
    when(repository.create(any(StoredCredential.class), any())).thenThrow(new IllegalStateException("duplicada"));

    assertThatThrownBy(() -> service.create(groq(null), who)).hasMessage("duplicada");
    verify(secrets).destroy(written);
  }

  @Test
  void aCreatedCredentialIsAuditedAndPublishedWithoutItsKey() {
    when(secrets.store(any(), any())).thenReturn(new VaultSecret("tpi/g03/llm-providers/global/x", 1));

    var saved = service.create(groq(null), who);

    var fact = ArgumentCaptor.forClass(ProviderAdminFact.class);
    verify(audit).append(fact.capture());
    verify(events).publish(fact.getValue());
    assertThat(fact.getValue().action()).isEqualTo(ProviderAdminFact.Action.CREATED);
    assertThat(fact.getValue().actor()).isEqualTo(who);
    assertThat(fact.getValue().occurredAt()).isEqualTo(ProviderAdminAuditTrails.NOW);
    assertThat(fact.getValue().credential()).isEqualTo(new ProviderAdminFact.Subject(
        saved.id(), "Groq", "openai-compatible", "GLOBAL", null, organization));
    assertThat(fact.getValue().toString() + fact.getValue().auditDetails())
        .doesNotContain("gsk_").doesNotContain("a91F").doesNotContain("tpi/g03").doesNotContain("api.groq.com");
  }

  @Test
  void aRejectedCreationLeavesNoAuditRow() {
    doThrow(new ProviderException("INVALID_CREDENTIAL", "apiKey es obligatoria", null)).when(adapter).validate(any());

    assertThatThrownBy(() -> service.create(groq(null), who)).isInstanceOf(ProviderException.class);

    verify(audit, never()).append(any());
    verify(events, never()).publish(any());
  }

  @Test
  void ifTheAuditRowFailsTheKeyAlreadyWrittenIsDeleted() {
    var written = new VaultSecret("p", 1);
    when(secrets.store(any(), any())).thenReturn(written);
    doThrow(new IllegalStateException("auditoría caída")).when(audit).append(any());

    assertThatThrownBy(() -> service.create(groq(null), who)).hasMessage("auditoría caída");

    verify(secrets).destroy(written);
    verify(events, never()).publish(any());
  }

  @Test
  void aFailedCompensationDoesNotHideTheOriginalError() {
    var written = new VaultSecret("p", 1);
    when(secrets.store(any(), any())).thenReturn(written);
    when(repository.create(any(StoredCredential.class), any())).thenThrow(new IllegalStateException("duplicada"));
    doThrow(new IllegalStateException("vault caído")).when(secrets).destroy(written);

    assertThatThrownBy(() -> service.create(groq(null), who)).hasMessage("duplicada");
  }

  @Test
  void theMaskShowsOnlyTheEndsOfTheFirstSecretField() {
    assertThat(ProviderCredentialService.mask(GROQ, Map.of("apiKey", "sk-ant-api03-xyz7Qx2"))).isEqualTo("sk-a••••7Qx2");
    assertThat(ProviderCredentialService.mask(GROQ, Map.of("apiKey", "corta"))).isEqualTo("••••••••");
    assertThat(ProviderCredentialService.mask(GROQ, Map.of("apiKey", "  "))).isEqualTo("No necesita clave");
    assertThat(ProviderCredentialService.mask(GROQ, Map.of())).isEqualTo("No necesita clave");
  }
}
