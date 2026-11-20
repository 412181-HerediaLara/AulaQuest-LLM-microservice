package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.RoutingSecretStore;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialAdminPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialInUseException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelLimitException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelNotRegistrableException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.CredentialField;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** ADR-027: lo que hace cada botón de la maqueta de Proveedores LLM, para cualquier protocolo. */
class ProviderCredentialAdminServiceTest {
  private static final ProviderCapabilities CAPS =
      new ProviderCapabilities(true, true, true, false, false, false, false, false, false);
  private static final UUID ID = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final CallerIdentity WHO = ProviderAdminAuditTrails.admin(ACTOR);
  private static final VaultSecret CURRENT = new VaultSecret("tpi/g03/llm-providers/global/" + ID, 3);

  private final ProviderCredentialRepository repository = mock(ProviderCredentialRepository.class);
  private final ProviderCredentialAdminRepository admin = mock(ProviderCredentialAdminRepository.class);
  private final RoutingSecretStore secrets = mock(RoutingSecretStore.class);
  private final ProviderRegistry registry = mock(ProviderRegistry.class);
  private final AiProviderAdapter adapter = mock(AiProviderAdapter.class);
  private final ProviderAdminAuditPort audit = mock(ProviderAdminAuditPort.class);
  private final ProviderAdminEventPort events = mock(ProviderAdminEventPort.class);
  private final ProviderAdminAuditTrail trail = ProviderAdminAuditTrails.recording(audit, events, repository);
  private ProviderCredentialAdminService service;

  @BeforeEach
  void setUp() {
    service = service(List.of());
    when(repository.inRequestOrganization(any())).thenReturn(true);
    // Sin lista fija salvo en los tests que la prueban.
    when(registry.required(any())).thenReturn(adapter);
    when(adapter.isRegistrable(any(), any())).thenReturn(true);
    when(adapter.registersEmbeddings(any())).thenReturn(true);
  }

  private ProviderCredentialAdminService service(List<String> allowedModels) {
    return new ProviderCredentialAdminService(
        repository, admin, new ProviderCredentialService(repository, admin, secrets, registry, trail), secrets, registry,
        new ProviderDiscovery(
            new ConnectionTestResults(Clock.fixed(Instant.parse("2026-10-19T12:00:00Z"), ZoneOffset.UTC)),
            new DiscoveryAllowlist(allowedModels)));
  }

  /** Anthropic: URL fija, solo API key (no asumimos OpenAI). */
  private void anthropic() {
    when(registry.required("anthropic")).thenReturn(adapter);
    when(adapter.descriptor()).thenReturn(new ProviderDescriptor("anthropic", "Anthropic", "1",
        List.of(new CredentialField("apiKey", "API key", true, true, null)), CAPS));
  }

  private void stored(String providerKey, Map<String, String> config, String state, UUID course) {
    when(repository.get(ID)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(ID, providerKey, "Proveedor"),
        new CredentialSecrets(null, null, "sk-a••••7Qx2", CURRENT.path(), CURRENT.version()),
        new CredentialStatus(config, state, Instant.parse("2026-09-03T10:00:00Z"), course, null))));
    when(secrets.resolve(CURRENT)).thenReturn(Map.of("apiKey", "sk-ant-actual"));
  }

  @Test
  void personalOperationsRejectStudentCredentialsAndCredentialsFromAnotherOrganization() {
    for (String credentialScope : List.of("STUDENT", "USER")) {
      when(repository.get(ID)).thenReturn(Optional.of(new Credential(
          new CredentialIdentity(ID, "anthropic", "Proveedor", UUID.randomUUID(), credentialScope),
          new CredentialSecrets(null, null, "mask", CURRENT.path(), CURRENT.version()),
          new CredentialStatus(Map.of(), "ACTIVE", Instant.now(), null, null, ACTOR))));
      when(repository.inRequestOrganization(ID)).thenReturn("STUDENT".equals(credentialScope));

      assertThatThrownBy(() -> service.updateMine(WHO, ID,
          new ProviderCredentialAdminService.CredentialEdit("new", null)))
          .isInstanceOf(ResourceNotFoundException.class);
      assertThatThrownBy(() -> service.rotateMine(WHO, ID, Map.of("apiKey", "new")))
          .isInstanceOf(ResourceNotFoundException.class);
      assertThatThrownBy(() -> service.removeMine(WHO, ID)).isInstanceOf(ResourceNotFoundException.class);
    }
    verify(admin, never()).updateDetails(any(), any(), any(), any());
    verify(admin, never()).rotate(any(), any(), any(), any());
    verify(repository, never()).disable(any());
    verify(secrets, never()).store(any(), any());
    verify(secrets, never()).destroy(any());
  }

  @Test
  void editingKeepsTheKeyAndRejectsOnlyARepeatedName() {
    when(registry.required("openai-compatible")).thenReturn(adapter);
    stored("openai-compatible", Map.of("baseUrl", "https://api.groq.com/openai/v1"), "ACTIVE", null);

    service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit("  Groq tutor  ", null), WHO);

    verify(admin).updateDetails(ID, "Groq tutor", Map.of("baseUrl", "https://api.groq.com/openai/v1"), ACTOR);
    verify(secrets, never()).store(any(), any());

    when(admin.nameTaken(null, "OpenAI", ID)).thenReturn(true);
    assertThatThrownBy(() -> service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit("OpenAI", null), WHO))
        .isInstanceOfSatisfying(CredentialConflictException.class, e -> assertThat(e.field()).isEqualTo("display_name"));

    // HU 10111: otra cuenta del mismo proveedor puede tener la misma URL; solo el nombre es único.
    service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit(null, Map.of("baseUrl", "https://api.openai.com/v1")), WHO);
    verify(admin).updateDetails(
        eq(ID), any(),
        eq(Map.of("baseUrl", "https://api.openai.com/v1")),
        eq(ACTOR));
  }

  // Issue 511: una credencial de la organización, que es la que se audita y además se publica.
  private UUID storedInAnOrganization(Map<String, String> config) {
    UUID organization = UUID.randomUUID();
    when(repository.get(ID)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(ID, "openai-compatible", "Proveedor", organization),
        new CredentialSecrets(null, null, "sk-a••••7Qx2", CURRENT.path(), CURRENT.version()),
        new CredentialStatus(config, "ACTIVE", Instant.parse("2026-09-03T10:00:00Z"), null, null))));
    when(secrets.resolve(CURRENT)).thenReturn(Map.of("apiKey", "sk-ant-actual"));
    return organization;
  }

  private ProviderAdminFact onlyFact() {
    var fact = org.mockito.ArgumentCaptor.forClass(ProviderAdminFact.class);
    verify(audit).append(fact.capture());
    verify(events).publish(fact.getValue());
    return fact.getValue();
  }

  @Test
  void anEditIsAuditedWithTheOldAndNewNameAndOnlyTheNamesOfTheChangedKeys() {
    UUID organization = storedInAnOrganization(
        Map.of("baseUrl", "https://user:secreto@api.groq.com/openai/v1", "region", "us"));

    service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit(
        "Groq tutor", Map.of("baseUrl", "https://api.groq.com/openai/v1?key=tok-123", "region", "us")), WHO);

    ProviderAdminFact fact = onlyFact();
    assertThat(fact.action()).isEqualTo(ProviderAdminFact.Action.UPDATED);
    assertThat(fact.actor()).isEqualTo(WHO);
    assertThat(fact.credential()).isEqualTo(new ProviderAdminFact.Subject(
        ID, "Groq tutor", "openai-compatible", "GLOBAL", null, organization));
    assertThat(fact.changes())
        .isEqualTo(new ProviderAdminFact.Changes("Proveedor", "Groq tutor", List.of("baseUrl")));
    assertThat(fact.toString() + fact.auditDetails())
        .doesNotContain("secreto").doesNotContain("tok-123").doesNotContain("groq.com").doesNotContain("7Qx2");
  }

  @Test
  void anEditThatChangesNothingWritesNothingAndLeavesNoAuditRow() {
    storedInAnOrganization(Map.of("baseUrl", "https://api.groq.com/openai/v1"));

    var same = service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit(
        "  Proveedor ", Map.of("baseUrl", "https://api.groq.com/openai/v1")), WHO);
    service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit(null, null), WHO);

    assertThat(same.displayName()).isEqualTo("Proveedor");
    assertThat(same.configuration()).containsEntry("baseUrl", "https://api.groq.com/openai/v1");
    verify(admin, never()).updateDetails(any(), any(), any(), any());
    verify(audit, never()).append(any());
    verify(events, never()).publish(any());
  }

  @Test
  void aRotationIsAuditedAfterTheRowIsRotatedAndSaysNothingAboutTheKey() {
    anthropic();
    UUID organization = storedInAnOrganization(Map.of());
    var next = new VaultSecret(CURRENT.path(), 4);
    when(secrets.store(any(), any())).thenReturn(next);

    service.rotate(null, ID, Map.of("apiKey", "sk-ant-api03-nueva9Zz1"), WHO);

    var order = inOrder(secrets, admin, audit);
    order.verify(secrets).store(any(), any());
    order.verify(admin).rotate(ID, next, "sk-a••••9Zz1", ACTOR);
    order.verify(audit).append(any());
    ProviderAdminFact fact = onlyFact();
    assertThat(fact.action()).isEqualTo(ProviderAdminFact.Action.SECRET_ROTATED);
    assertThat(fact.credential().organizationId()).isEqualTo(organization);
    assertThat(fact.changes()).isNull();
    assertThat(fact.toString() + fact.auditDetails())
        .doesNotContain("nueva9Zz1").doesNotContain("9Zz1").doesNotContain("7Qx2").doesNotContain(CURRENT.path());
  }

  @Test
  void aRemovalIsAuditedWithWhoRemovedItAfterTheRowIsDisabled() {
    storedInAnOrganization(Map.of());

    service.remove(null, ID, WHO);

    var order = inOrder(secrets, admin, repository, audit);
    order.verify(admin).archiveModelsOf(ID);
    order.verify(repository).disable(ID);
    order.verify(audit).append(any());
    order.verify(secrets).destroy(CURRENT);
    ProviderAdminFact fact = onlyFact();
    assertThat(fact.action()).isEqualTo(ProviderAdminFact.Action.DISABLED);
    assertThat(fact.actor().delegatedUserId()).isEqualTo(ACTOR);
    assertThat(fact.credential().displayName()).isEqualTo("Proveedor");
  }

  // PR 536: si la baja no se puede registrar, la transacción se revierte y la credencial sigue activa.
  @Test
  void aRemovalThatCannotBeAuditedKeepsTheKeyInTheVault() {
    storedInAnOrganization(Map.of());
    doThrow(new IllegalStateException("audit_events no responde")).when(audit).append(any());

    assertThatThrownBy(() -> service.remove(null, ID, WHO)).isInstanceOf(IllegalStateException.class);

    verify(secrets, never()).destroy(any());
  }

  @Test
  void aRemovalThatCannotBePublishedKeepsTheKeyInTheVault() {
    storedInAnOrganization(Map.of());
    when(events.publish(any())).thenThrow(new IllegalStateException("event_outbox no responde"));

    assertThatThrownBy(() -> service.remove(null, ID, WHO)).isInstanceOf(IllegalStateException.class);

    verify(secrets, never()).destroy(any());
  }

  @Test
  void aConfirmedRemovalStandsEvenIfTheVaultCannotDeleteTheKey() {
    storedInAnOrganization(Map.of());
    doThrow(new SecretStoreUnavailableException(new IllegalStateException("vault caído")))
        .when(secrets).destroy(CURRENT);

    service.remove(null, ID, WHO);

    verify(repository).disable(ID);
    assertThat(onlyFact().action()).isEqualTo(ProviderAdminFact.Action.DISABLED);
  }

  // La base sigue apuntando a la versión anterior de la key: no se borra ni se despierta nada.
  @Test
  void aRotationThatCannotBeAuditedFailsAndLeavesTheCurrentKeyInPlace() {
    var wakeup = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup.class);
    service.setHoldWakeup(wakeup);
    anthropic();
    storedInAnOrganization(Map.of());
    when(secrets.store(any(), any())).thenReturn(new VaultSecret(CURRENT.path(), 4));
    var failure = new IllegalStateException("audit_events no responde");
    doThrow(failure).when(audit).append(any());

    assertThatThrownBy(() -> service.rotate(null, ID, Map.of("apiKey", "sk-ant-api03-nueva9Zz1"), WHO))
        .isSameAs(failure);

    verify(secrets, never()).destroy(any());
    verify(events, never()).publish(any());
    verify(wakeup, never()).review();
  }

  @Test
  void aRejectedOperationLeavesNoAuditRow() {
    storedInAnOrganization(Map.of());
    when(admin.usages(ID)).thenReturn(List.of(
        new ProviderCredentialAdminPort.Usage("TUTOR", "principal", UUID.randomUUID(), "claude", null)));
    when(admin.nameTaken(null, "OpenAI", ID)).thenReturn(true);
    when(adapter.discoverModels(any()))
        .thenThrow(new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "401", null));

    assertThatThrownBy(() -> service.remove(null, ID, WHO)).isInstanceOf(CredentialInUseException.class);
    assertThatThrownBy(() -> service.update(null, ID,
        new ProviderCredentialAdminService.CredentialEdit("OpenAI", null), WHO))
        .isInstanceOf(CredentialConflictException.class);
    assertThatThrownBy(() -> service.rotate(null, ID, Map.of("apiKey", "sk-ant-mala"), WHO))
        .isInstanceOf(ProviderException.class);
    when(repository.get(ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.remove(null, ID, WHO)).isInstanceOf(ResourceNotFoundException.class);

    verify(audit, never()).append(any());
    verify(events, never()).publish(any());
  }

  @Test
  void aPersonalKeyIsAuditedWithItsOwnerAsTheActorAndIsNotPublished() {
    when(repository.get(ID)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(ID, "anthropic", "Mi key", UUID.randomUUID(), "USER"),
        new CredentialSecrets(null, null, "mask", CURRENT.path(), CURRENT.version()),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now(), null, null, ACTOR))));
    when(repository.inRequestOrganization(ID)).thenReturn(true);

    service.removeMine(WHO, ID);

    var fact = org.mockito.ArgumentCaptor.forClass(ProviderAdminFact.class);
    verify(audit).append(fact.capture());
    assertThat(fact.getValue().action()).isEqualTo(ProviderAdminFact.Action.DISABLED);
    assertThat(fact.getValue().credential().scope()).isEqualTo("USER");
    assertThat(fact.getValue().actor()).isEqualTo(WHO);
    verify(events, never()).publish(any());
  }

  @Test
  void aRotatedKeyWithoutACourseReviewsEverythingTheCoursesHeld() {
    var wakeup = mock(ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup.class);
    service.setHoldWakeup(wakeup);
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(secrets.store(new SecretSlot(ID, null, null, null, CURRENT), Map.of("apiKey", "sk-ant-api03-nueva9Zz1")))
        .thenReturn(new VaultSecret(CURRENT.path(), 4));

    service.rotate(null, ID, Map.of("apiKey", "sk-ant-api03-nueva9Zz1"), WHO);

    verify(wakeup).review();
  }

  @Test
  void rotatingProbesTheNewKeyFirstAndKeepsTheSameId() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    var next = new VaultSecret(CURRENT.path(), 4);
    when(secrets.store(new SecretSlot(ID, null, null, null, CURRENT), Map.of("apiKey", "sk-ant-api03-nueva9Zz1"))).thenReturn(next);

    service.rotate(null, ID, Map.of("apiKey", "sk-ant-api03-nueva9Zz1"), WHO);

    var order = inOrder(adapter, secrets, admin);
    order.verify(adapter).discoverModels(any());
    order.verify(secrets).store(new SecretSlot(ID, null, null, null, CURRENT), Map.of("apiKey", "sk-ant-api03-nueva9Zz1"));
    order.verify(admin).rotate(ID, next, "sk-a••••9Zz1", ACTOR);
  }

  @Test
  void ifTheProviderRejectsTheNewKeyTheCurrentOneStays() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(adapter.discoverModels(any()))
        .thenThrow(new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "401", null));

    assertThatThrownBy(() -> service.rotate(null, ID, Map.of("apiKey", "sk-ant-mala"), WHO))
        .isInstanceOf(ProviderException.class);
    verify(secrets, never()).store(any(), any());
    verify(admin, never()).rotate(any(), any(), anyString(), any());
  }

  @Test
  void aProviderInUseCannotBeRemovedAndSaysWhoUsesIt() {
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(admin.usages(ID)).thenReturn(List.of(
        new ProviderCredentialAdminPort.Usage("TUTOR", "respaldo 1", UUID.randomUUID(), "claude-haiku-5-5", null)));

    assertThatThrownBy(() -> service.remove(null, ID, WHO))
        .isInstanceOfSatisfying(CredentialInUseException.class,
            e -> assertThat(e.usages()).containsExactly("TUTOR · respaldo 1 · claude-haiku-5-5"));
    verify(secrets, never()).destroy(any());
    verify(repository, never()).disable(any());
  }

  @Test
  void removingAFreeProviderArchivesItsModelsDisablesItAndThenDeletesItsKeyFromTheVault() {
    stored("anthropic", Map.of(), "ACTIVE", null);

    service.remove(null, ID, WHO);

    var order = inOrder(secrets, admin, repository);
    order.verify(admin).archiveModelsOf(ID);
    order.verify(repository).disable(ID);
    order.verify(secrets).destroy(CURRENT);
  }

  @Test
  void onlyActiveGlobalProvidersCanBeManagedHere() {
    stored("anthropic", Map.of(), "DISABLED", null);
    assertThatThrownBy(() -> service.remove(null, ID, WHO)).isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CREDENTIAL_NOT_ACTIVE:409"));
    assertThatThrownBy(() -> service.testConnection(null, ID)).isInstanceOf(ResourceNotFoundException.class);

    stored("anthropic", Map.of(), "ACTIVE", UUID.randomUUID());
    assertThatThrownBy(() -> service.testConnection(null, ID)).isInstanceOf(ResourceNotFoundException.class);

    when(repository.get(ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.rotate(null, ID, Map.of(), WHO)).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void aGlobalKeyOfAnotherOrganizationDoesNotExistForTheCaller() {
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(repository.inRequestOrganization(ID)).thenReturn(false);
    var edit = new ProviderCredentialAdminService.CredentialEdit("Otro", null);

    assertThatThrownBy(() -> service.update(null, ID, edit, WHO)).isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.rotate(null, ID, Map.of("apiKey", "sk"), WHO)).isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.remove(null, ID, WHO)).isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.testConnection(null, ID)).isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.registerModel(null, ID, "claude", null)).isInstanceOf(ResourceNotFoundException.class);

    verify(admin, never()).updateDetails(any(), any(), any(), any());
    verify(admin, never()).rotate(any(), any(), any(), any());
    verify(admin, never()).register(any(), any(), any(), any());
    verify(secrets, never()).store(any(), any());
    verify(secrets, never()).destroy(any());
    verify(secrets, never()).resolve(any());
    verify(repository, never()).disable(any());
    verify(adapter, never()).discoverModels(any());
  }

  @Test
  void aModelOfAnotherScopeAnswersLikeOneThatDoesNotExist() {
    UUID deployment = UUID.randomUUID();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(admin.credentialOf(deployment)).thenReturn(ID);
    when(repository.inRequestOrganization(ID)).thenReturn(false);

    assertThatThrownBy(() -> service.removeModel(null, deployment))
        .isInstanceOf(ResourceNotFoundException.class).hasMessage("El modelo no existe");
    assertThatThrownBy(() -> service.removeModel(UUID.randomUUID(), deployment))
        .isInstanceOf(ResourceNotFoundException.class).hasMessage("El modelo no existe");
    assertThatThrownBy(() -> service.removeModel(null, UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class).hasMessage("El modelo no existe");

    verify(repository, never()).archiveCandidate(any());
  }

  @Test
  void courseAndPersonalKeysDoNotDependOnTheOrganizationCheck() {
    UUID course = UUID.randomUUID();
    stored("anthropic", Map.of(), "ACTIVE", course);
    when(repository.inRequestOrganization(ID)).thenReturn(false);
    when(adapter.discoverModels(any())).thenReturn(List.of());

    assertThat(service.testConnection(course, ID).models()).isEmpty();

    verify(repository, never()).inRequestOrganization(any());
  }

  @Test
  void testingAConnectionReturnsTheModelsAndTheirKindWithoutSavingAnything() {
    when(registry.required("gemini")).thenReturn(adapter);
    when(adapter.descriptor()).thenReturn(new ProviderDescriptor("gemini", "Gemini", "1",
        List.of(new CredentialField("apiKey", "API key", true, true, null)), CAPS));
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("gemini-2.5-flash", "Gemini 2.5 Flash", null, CAPS, Map.of()),
        new ModelDescriptor("text-embedding-004", "Embedding 004", null, CAPS, Map.of())));

    var result = service.testConnection("gemini", Map.of(), Map.of("apiKey", "AIza-ejemplo"));

    assertThat(result.latencyMs()).isNotNegative();
    assertThat(result.models()).extracting(ProviderCredentialAdminService.DiscoveredModel::kind)
        .containsExactly("chat", "embedding");
    assertThat(result.models()).allSatisfy(m -> assertThat(m.recommendedFor()).isEmpty());
    verify(secrets, never()).store(any(), any());
    verify(repository, never()).create(any(ProviderCredentialPort.StoredCredential.class), any());
  }

  @Test
  void testingAConnectionMarksTheModelRecommendedForEachFunction() {
    when(registry.required("openai-compatible")).thenReturn(adapter);
    when(adapter.descriptor()).thenReturn(new ProviderDescriptor("openai-compatible", "OpenAI compatible", "1",
        List.of(new CredentialField("apiKey", "API key", true, true, null)), CAPS));
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("openai/gpt-oss-120b", "openai/gpt-oss-120b", null, CAPS, Map.of()),
        new ModelDescriptor("qwen/qwen3.8-27b", "qwen/qwen3.8-27b", null, CAPS, Map.of()),
        new ModelDescriptor("meta-llama/llama-3.3-70b-instruct", "Llama", null, CAPS, Map.of())));

    var result = service.testConnection("openai-compatible", Map.of(), Map.of("apiKey", "synthetic-key"));

    assertThat(result.models()).extracting(ProviderCredentialAdminService.DiscoveredModel::recommendedFor)
        .containsExactly(List.of("tutor", "generator"), List.of("evaluator"), List.of());
  }

  @Test
  void testingAStoredProviderUsesItsKeyFromTheVault() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(adapter.discoverModels(any())).thenReturn(List.of());

    service.testConnection(null, ID);

    verify(adapter).discoverModels(org.mockito.ArgumentMatchers.argThat(
        material -> "sk-ant-actual".equals(material.secrets().get("apiKey"))));
  }

  @Test
  void aFullProviderOnlyOffersItsRegisteredModels() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("claude-sonnet-5-5", "Sonnet", null, CAPS, Map.of()),
        new ModelDescriptor("claude-haiku-5-5", "Haiku", null, CAPS, Map.of()),
        new ModelDescriptor("claude-opus-5-5", "Opus", null, CAPS, Map.of()),
        new ModelDescriptor("claude-fable-5-1", "Fable", null, CAPS, Map.of())));
    when(admin.liveModels(ID)).thenReturn(List.of(
        new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-sonnet-5-5", "chat"),
        new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-haiku-5-5", "chat"),
        new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-opus-5-5", "chat")));

    var result = service.testConnection(null, ID);

    assertThat(result.models()).extracting(ProviderCredentialAdminService.DiscoveredModel::modelId)
        .containsExactly("claude-sonnet-5-5", "claude-haiku-5-5", "claude-opus-5-5");
  }

  @Test
  void aProviderWithRoomOffersItsWholeCatalogAndFreeingASlotNeedsNoNewProbe() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("claude-sonnet-5-5", "Sonnet", null, CAPS, Map.of()),
        new ModelDescriptor("claude-haiku-5-5", "Haiku", null, CAPS, Map.of()),
        new ModelDescriptor("claude-opus-5-5", "Opus", null, CAPS, Map.of()),
        new ModelDescriptor("claude-fable-5-1", "Fable", null, CAPS, Map.of())));
    var sonnet = new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-sonnet-5-5", "chat");
    var haiku = new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-haiku-5-5", "chat");
    var opus = new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-opus-5-5", "chat");
    when(admin.liveModels(ID)).thenReturn(List.of(sonnet, haiku, opus), List.of(sonnet, haiku));

    assertThat(service.testConnection(null, ID).models()).hasSize(3);
    assertThat(service.testConnection(null, ID).models()).hasSize(4);
    verify(adapter, times(1)).discoverModels(any());
  }

  @Test
  void aStoredProviderIsProbedOncePerMinuteUntilItsKeyOrConfigurationChanges() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(adapter.discoverModels(any())).thenReturn(List.of());
    when(secrets.store(any(), any())).thenReturn(new VaultSecret(CURRENT.path(), 4));

    for (int i = 0; i < 20; i++) {
      service.testConnection(null, ID);
    }
    verify(adapter, times(1)).discoverModels(any());

    service.rotate(null, ID, Map.of("apiKey", "sk-ant-api03-nueva9Zz1"), WHO);
    service.testConnection(null, ID);
    verify(adapter, times(3)).discoverModels(any());

    service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit("Otro nombre", null), WHO);
    service.testConnection(null, ID);
    verify(adapter, times(4)).discoverModels(any());
  }

  @Test
  void removingAProviderForgetsItsLastConnectionTest() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(adapter.discoverModels(any())).thenReturn(List.of());
    service.testConnection(null, ID);

    service.remove(null, ID, WHO);
    service.testConnection(null, ID);

    verify(adapter, times(2)).discoverModels(any());
  }

  @Test
  void aRejectedStoredProviderIsNotCalledAgainWithinTheMinute() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(adapter.discoverModels(any()))
        .thenThrow(new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "key revocada"));

    for (int i = 0; i < 5; i++) {
      assertThatThrownBy(() -> service.testConnection(null, ID)).isInstanceOf(ProviderException.class);
    }
    verify(adapter, times(1)).discoverModels(any());
  }

  @Test
  void aStoredProviderThatIsDownIsNotCalledOnEveryReload() {
    anthropic();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(adapter.discoverModels(any())).thenThrow(new ProviderException("PROVIDER_HTTP_503", "no responde"));

    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> service.testConnection(null, ID)).isInstanceOf(ProviderException.class);
    }
    verify(adapter, times(1)).discoverModels(any());
  }

  @Test
  void discoverableFollowsTheAllowlist() {
    var allowed = service(List.of("openai/gpt-oss-120b"));

    assertThat(allowed.discoverable("openai/gpt-oss-120b")).isTrue();
    assertThat(allowed.discoverable("openai/gpt-4o")).isFalse();
  }

  @Test
  void discoveryOffersOnlyTheAllowedModels() {
    when(registry.required("openai-compatible")).thenReturn(adapter);
    when(adapter.descriptor()).thenReturn(new ProviderDescriptor("openai-compatible", "OpenAI compatible", "1",
        List.of(new CredentialField("apiKey", "API key", true, true, null)), CAPS));
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("openai/gpt-oss-120b:free", "gpt-oss-120b", null, CAPS, Map.of()),
        new ModelDescriptor("models/gemini-2.5-flash", "Gemini 2.5 Flash", null, CAPS, Map.of()),
        new ModelDescriptor("anthropic/claude-3-opus", "Claude", null, CAPS, Map.of())));

    var result = service(List.of("openai/gpt-oss-120b", "gemini-2.5-flash"))
        .testConnection("openai-compatible", Map.of(), Map.of("apiKey", "sk-or-ejemplo"));

    assertThat(result.models()).extracting(ProviderCredentialAdminService.DiscoveredModel::modelId)
        .containsExactly("openai/gpt-oss-120b:free", "models/gemini-2.5-flash");
  }

  @Test
  void aProviderAcceptsUpToThreeModelsAndRegisteringOneTwiceReturnsTheSameOne() {
    stored("anthropic", Map.of(), "ACTIVE", null);
    var sonnet = new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-sonnet-5-5", "chat");
    when(admin.liveModels(ID)).thenReturn(List.of(sonnet));
    when(admin.register(ID, "anthropic", "claude-haiku-5-5", "chat"))
        .thenReturn(new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-haiku-5-5", "chat"));

    assertThat(service.registerModel(null, ID, "claude-sonnet-5-5", null).id()).isEqualTo(sonnet.id());
    assertThat(service.registerModel(null, ID, " claude-haiku-5-5 ", null).modelId()).isEqualTo("claude-haiku-5-5");

    when(admin.liveModels(ID)).thenReturn(List.of(sonnet, sonnet, sonnet));
    assertThatThrownBy(() -> service.registerModel(null, ID, "claude-opus-5-5", null)).isInstanceOf(ModelLimitException.class);
  }

  @Test
  void archivedModelsStillInUseDoNotTakeASlotNorAnswerARegistration() {
    stored("anthropic", Map.of(), "ACTIVE", null);
    var archived = new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-sonnet-5-5", "chat");
    var fresh = new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-sonnet-5-5", "chat");
    when(admin.models(ID)).thenReturn(List.of(archived, archived, archived));
    when(admin.liveModels(ID)).thenReturn(List.of());
    when(admin.register(ID, "anthropic", "claude-sonnet-5-5", "chat")).thenReturn(fresh);

    assertThat(service.registerModel(null, ID, "claude-sonnet-5-5", null).id()).isEqualTo(fresh.id());
  }

  @Test
  void onlyAllowedModelsCanBeRegistered() {
    stored("anthropic", Map.of(), "ACTIVE", null);
    var legacy = new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-opus-5-5", "chat");
    when(admin.liveModels(ID)).thenReturn(List.of(legacy));
    var restricted = service(List.of("claude-haiku-5-5"));

    assertThatThrownBy(() -> restricted.registerModel(null, ID, "claude-sonnet-5-5", null))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_MODEL_NOT_ENABLED:422")).hasMessageContaining("claude-sonnet-5-5");
    assertThat(restricted.registerModel(null, ID, "claude-opus-5-5", null).id()).isEqualTo(legacy.id());
    verify(admin, never()).register(any(), any(), any(), any());
  }

  @Test
  void aChatModelOutsideTheProviderListIsNotRegistered() {
    stored("openai-compatible", Map.of("baseUrl", "https://openrouter.ai/api/v1"), "ACTIVE", null);
    when(admin.liveModels(ID)).thenReturn(List.of());
    when(adapter.isRegistrable(any(), eq("anthropic/claude-opus-4.6"))).thenReturn(false);

    assertThatThrownBy(() -> service.registerModel(null, ID, "anthropic/claude-opus-4.6", null))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessageContaining("anthropic/claude-opus-4.6 no está disponible");
    verify(admin, never()).register(any(), any(), any(), any());
  }

  @Test
  void embeddingsSkipTheProviderList() {
    stored("openai-compatible", Map.of("baseUrl", "http://localhost:11434/v1"), "ACTIVE", null);
    when(admin.liveModels(ID)).thenReturn(List.of());
    when(adapter.isRegistrable(any(), any())).thenReturn(false);
    when(admin.register(ID, "openai-compatible", "nomic-embed-text", "embedding"))
        .thenReturn(new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "nomic-embed-text", "embedding"));

    assertThat(service.registerModel(null, ID, "nomic-embed-text", "embedding").kind()).isEqualTo("embedding");
  }

  @Test
  void anEmbeddingOnlyProviderRegistersItsModelAsEmbeddingEvenIfTheNameDoesNotSayIt() {
    stored("onnx-local", Map.of(), "ACTIVE", null);
    when(adapter.embeddingOnly()).thenReturn(true);
    when(admin.liveModels(ID)).thenReturn(List.of());
    when(admin.register(ID, "onnx-local", "multilingual-e5-base", "embedding"))
        .thenReturn(new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "multilingual-e5-base", "embedding"));

    assertThat(service.registerModel(null, ID, "multilingual-e5-base", null).kind()).isEqualTo("embedding");
    verify(admin).register(ID, "onnx-local", "multilingual-e5-base", "embedding");
  }

  @Test
  void anEmbeddingOnlyProviderReturnsTheExistingModelWhenTheKindMatches() {
    stored("onnx-local", Map.of(), "ACTIVE", null);
    var existing = new ProviderCredentialAdminPort.Model(
        UUID.randomUUID(), "multilingual-e5-base", "embedding");
    when(adapter.embeddingOnly()).thenReturn(true);
    when(admin.liveModels(ID)).thenReturn(List.of(existing));

    assertThat(service.registerModel(null, ID, "multilingual-e5-base", "embedding").id())
        .isEqualTo(existing.id());
    verify(admin, never()).register(any(), any(), any(), any());
  }

  @Test
  void anEmbeddingOnlyProviderDoesNotRegisterAChatModel() {
    stored("onnx-local", Map.of(), "ACTIVE", null);
    when(adapter.embeddingOnly()).thenReturn(true);
    when(admin.liveModels(ID)).thenReturn(List.of());

    assertThatThrownBy(() -> service.registerModel(null, ID, "multilingual-e5-base", "chat"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessageContaining("solo genera embeddings");
    verify(admin, never()).register(any(), any(), any(), any());
  }

  @Test
  void anEmbeddingOnlyProviderRejectsAnExistingModelWithAnotherKind() {
    stored("onnx-local", Map.of(), "ACTIVE", null);
    when(adapter.embeddingOnly()).thenReturn(true);
    when(admin.liveModels(ID)).thenReturn(List.of(
        new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "multilingual-e5-base", "chat")));

    assertThatThrownBy(() -> service.registerModel(null, ID, "multilingual-e5-base", "embedding"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessageContaining("ya está registrado como chat");
    verify(admin, never()).register(any(), any(), any(), any());
  }

  @Test
  void anyProviderRejectsAnExistingModelWithAnotherKind() {
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(admin.liveModels(ID)).thenReturn(List.of(
        new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "claude-sonnet-5-5", "chat")));

    assertThatThrownBy(() -> service.registerModel(null, ID, "claude-sonnet-5-5", "embedding"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessageContaining("ya está registrado como chat");
    verify(admin, never()).register(any(), any(), any(), any());
  }

  @Test
  void testingAnEmbeddingOnlyProviderOffersItsModelAsEmbedding() {
    when(registry.required("onnx-local")).thenReturn(adapter);
    when(adapter.embeddingOnly()).thenReturn(true);
    when(adapter.descriptor()).thenReturn(new ProviderDescriptor("onnx-local", "ONNX local", "1", List.of(), CAPS));
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("multilingual-e5-base", "multilingual-e5-base", null, CAPS, Map.of())));

    var result = service.testConnection("onnx-local", Map.of(), Map.of());

    assertThat(result.models()).extracting(ProviderCredentialAdminService.DiscoveredModel::kind)
        .containsExactly("embedding");
  }

  @Test
  void testingAnEmbeddingOnlyProviderDoesNotInferOrRejectByModelName() {
    when(adapter.embeddingOnly()).thenReturn(true);
    when(adapter.descriptor()).thenReturn(new ProviderDescriptor("onnx-local", "ONNX local", "1", List.of(), CAPS));
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("typesafe/jev-embed", "Jev", null, CAPS, Map.of()),
        new ModelDescriptor("llama-guard-3", "Guard", null, CAPS, Map.of())));

    var result = service.testConnection("onnx-local", Map.of(), Map.of());

    assertThat(result.models()).extracting(ProviderCredentialAdminService.DiscoveredModel::kind)
        .containsOnly("embedding");
  }

  @Test
  void aModerationOnlyKeyDoesNotRegisterEmbeddings() {
    stored("openai-compatible", Map.of("baseUrl", "https://api.openai.com/v1"), "ACTIVE", null);
    when(admin.liveModels(ID)).thenReturn(List.of());
    when(adapter.registersEmbeddings(any())).thenReturn(false);

    assertThatThrownBy(() -> service.registerModel(null, ID, "text-embedding-3-small", "embedding"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessageContaining("text-embedding-3-small no está disponible");
    verify(admin, never()).register(any(), any(), any(), any());
  }

  @Test
  void askingForEmbeddingDoesNotSkipTheListForAChatModel() {
    stored("openai-compatible", Map.of("baseUrl", "https://openrouter.ai/api/v1"), "ACTIVE", null);
    when(admin.liveModels(ID)).thenReturn(List.of());
    when(adapter.isRegistrable(any(), eq("meta-llama/llama-3.3-70b-instruct"))).thenReturn(false);

    assertThatThrownBy(() -> service.registerModel(null, ID, "meta-llama/llama-3.3-70b-instruct", "embedding"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessageContaining("no está disponible");
    verify(admin, never()).register(any(), any(), any(), any());
  }

  @Test
  void eachCourseOnlyManagesItsOwnKeysAndTheGlobalScopeIsSeparate() {
    UUID course = UUID.randomUUID();
    stored("anthropic", Map.of(), "ACTIVE", course);

    assertThatThrownBy(() -> service.testConnection(UUID.randomUUID(), ID)).isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.remove(null, ID, WHO)).isInstanceOf(ResourceNotFoundException.class);

    service.remove(course, ID, WHO);
    verify(secrets).destroy(CURRENT);
    verify(repository).disable(ID);
  }

  @Test
  void aCourseListsItsCardsWithModelsAndUsage() {
    UUID course = UUID.randomUUID();
    stored("anthropic", Map.of(), "ACTIVE", course);
    when(admin.activeCredentialIds(course)).thenReturn(List.of(ID));
    when(admin.models(ID)).thenReturn(List.of());
    when(admin.usages(ID)).thenReturn(List.of(
        new ProviderCredentialAdminPort.Usage("TUTOR", "principal", UUID.randomUUID(), "claude", course)));

    var cards = service.cards(course);

    assertThat(cards).hasSize(1);
    assertThat(cards.getFirst().view().mask()).isEqualTo("sk-a••••7Qx2");
    assertThat(cards.getFirst().usages().getFirst().courseCohortId()).isEqualTo(course);
  }

  @Test
  void aCourseUsageIsNamedWhenTheProviderCannotBeRemoved() {
    UUID course = UUID.randomUUID();
    stored("anthropic", Map.of(), "ACTIVE", null);
    when(admin.usages(ID)).thenReturn(List.of(
        new ProviderCredentialAdminPort.Usage("TUTOR", "principal", UUID.randomUUID(), "claude", course)));

    assertThatThrownBy(() -> service.remove(null, ID, WHO)).isInstanceOfSatisfying(CredentialInUseException.class,
        e -> assertThat(e.usages()).containsExactly("TUTOR · principal · claude · curso " + course));
  }

  @Test
  void theKindComesFromTheRequestOrFromTheName() {
    assertThat(ProviderCredentialAdminService.kindOf("text-embedding-3-small", null)).isEqualTo("embedding");
    assertThat(ProviderCredentialAdminService.kindOf("mistral-embed", " ")).isEqualTo("embedding");
    assertThat(ProviderCredentialAdminService.kindOf("llama-3.3-70b-versatile", null)).isEqualTo("chat");
    assertThat(ProviderCredentialAdminService.kindOf("modelo-propio", "EMBEDDING")).isEqualTo("embedding");
    assertThatThrownBy(() -> ProviderCredentialAdminService.kindOf("x", "imagen"))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("VALIDATION_ERROR:422"));
  }

  @Test
  void aModerationClassifierIsRegisteredAsModeration() {
    assertThat(ProviderCredentialAdminService.kindOf("openai/gpt-oss-safeguard-20b", null)).isEqualTo("moderation");
    assertThat(ProviderCredentialAdminService.kindOf("omni-moderation-latest", " Moderation ")).isEqualTo("moderation");
    assertThatThrownBy(() -> ProviderCredentialAdminService.kindOf("openai/gpt-oss-20b", "moderation"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessageContaining("no es un clasificador de moderación");
    assertThatThrownBy(() -> ProviderCredentialAdminService.kindOf("openai/gpt-oss-safeguard-20b", "chat"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessageContaining("es un clasificador de moderación");
  }

  @Test
  void theSafeguardIsRegisteredFromTheProviderListAsModeration() {
    stored("openai-compatible", Map.of("baseUrl", "https://api.groq.com/openai/v1"), "ACTIVE", null);
    when(admin.liveModels(ID)).thenReturn(List.of());
    when(adapter.isRegistrable(any(), eq("openai/gpt-oss-safeguard-20b"))).thenReturn(true);
    when(admin.register(ID, "openai-compatible", "openai/gpt-oss-safeguard-20b", "moderation"))
        .thenReturn(new ProviderCredentialAdminPort.Model(UUID.randomUUID(), "openai/gpt-oss-safeguard-20b",
            "moderation"));

    assertThat(service.registerModel(null, ID, "openai/gpt-oss-safeguard-20b", null).kind()).isEqualTo("moderation");
  }

  @Test
  void aConnectionTestOffersBothModerationClassifiersAsRecommended() {
    when(registry.required("openai-compatible")).thenReturn(adapter);
    when(adapter.descriptor()).thenReturn(new ProviderDescriptor("openai-compatible", "OpenAI compatible", "1",
        List.of(new CredentialField("apiKey", "API key", true, true, null)), CAPS));
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("omni-moderation-latest", "omni-moderation-latest", null, CAPS, Map.of()),
        new ModelDescriptor("openai/gpt-oss-safeguard-20b", "safeguard", null, CAPS, Map.of())));

    var result = service.testConnection("openai-compatible", Map.of(), Map.of("apiKey", "synthetic-key"));

    assertThat(result.models()).allSatisfy(m -> {
      assertThat(m.kind()).isEqualTo("moderation");
      assertThat(m.recommendedFor()).containsExactly("social_moderation");
    });
  }

  @Test
  void aModelInUseCannotBeRemoved() {
    stored("anthropic", Map.of(), "ACTIVE", null);
    UUID model = UUID.randomUUID();
    when(admin.credentialOf(model)).thenReturn(ID);
    when(admin.deploymentUsages(model)).thenReturn(List.of("TUTOR · principal"));

    assertThatThrownBy(() -> service.removeModel(null, model)).isInstanceOf(CredentialInUseException.class);
    verify(repository, never()).archiveCandidate(model);

    when(admin.deploymentUsages(model)).thenReturn(List.of());
    when(admin.liveModels(ID)).thenReturn(List.of(new ProviderCredentialAdminPort.Model(model, "m", "chat")));
    service.removeModel(null, model);
    verify(repository).archiveCandidate(model);

    when(admin.credentialOf(model)).thenReturn(null);
    assertThatThrownBy(() -> service.removeModel(null, model)).isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void archivingAnEvaluatorCandidateNotifiesTheCoursesPinnedToIt() {
    UUID model = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    // Sin el puerto de avisos (tests que no lo usan) solo archiva.
    service.archiveEvaluatorCandidate(model, actor);
    verify(repository).archiveCandidate(model);

    var notices = mock(CourseEvaluatorNoticePort.class);
    when(notices.notifyCoursesPinnedTo(model, actor)).thenReturn(2);
    service.setEvaluatorNotices(notices);
    service.archiveEvaluatorCandidate(model, actor);

    verify(repository, times(2)).archiveCandidate(model);
    verify(notices).notifyCoursesPinnedTo(model, actor);
  }

  @Test
  void theRequestLimitIsSetOrClearedOnlyOnAnExistingGlobalDeployment() {
    UUID model = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    stored("openai-compatible", Map.of(), "ACTIVE", null);
    when(admin.credentialOf(model)).thenReturn(ID);
    when(admin.replaceMaxRequestTokens(model, 7000))
        .thenReturn(Optional.of(new ProviderCredentialAdminPort.PreviousRequestLimit(null)));
    when(admin.replaceMaxRequestTokens(model, null))
        .thenReturn(Optional.of(new ProviderCredentialAdminPort.PreviousRequestLimit(7000)));

    assertThat(service.replaceRequestLimit(model, 7000, actor)).isEqualTo(7000);
    assertThat(service.replaceRequestLimit(model, null, actor)).isNull();
    verify(admin).replaceMaxRequestTokens(model, 7000);
    verify(admin).replaceMaxRequestTokens(model, null);

    assertThatThrownBy(() -> service.replaceRequestLimit(model, 0, actor)).isInstanceOf(IllegalArgumentException.class);
    stored("openai-compatible", Map.of(), "ACTIVE", UUID.randomUUID());
    assertThatThrownBy(() -> service.replaceRequestLimit(model, 7000, actor))
        .isInstanceOf(ResourceNotFoundException.class);
    when(admin.credentialOf(model)).thenReturn(null);
    assertThatThrownBy(() -> service.replaceRequestLimit(model, 7000, actor))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(admin, times(2)).replaceMaxRequestTokens(eq(model), any());
  }

  @Test
  void aDeploymentThatDisappearsBeforeTheUpdateAnswersNotFound() {
    UUID model = UUID.randomUUID();
    stored("openai-compatible", Map.of(), "ACTIVE", null);
    when(admin.credentialOf(model)).thenReturn(ID);
    when(admin.replaceMaxRequestTokens(model, 7000)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.replaceRequestLimit(model, 7000, UUID.randomUUID()))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void anArchivedModelStillInUseAnswersWithItsUsagesAndOneUnusedIsGone() {
    stored("anthropic", Map.of(), "ACTIVE", null);
    UUID model = UUID.randomUUID();
    when(admin.credentialOf(model)).thenReturn(ID);
    when(admin.liveModels(ID)).thenReturn(List.of());
    when(admin.deploymentUsages(model)).thenReturn(List.of("TUTOR · principal"));

    assertThatThrownBy(() -> service.removeModel(null, model)).isInstanceOf(CredentialInUseException.class);

    when(admin.deploymentUsages(model)).thenReturn(List.of());
    assertThatThrownBy(() -> service.removeModel(null, model)).isInstanceOf(ResourceNotFoundException.class);
    verify(repository, never()).archiveCandidate(model);
  }

  @Test
  void listsModelsAndUsagesForTheCard() {
    UUID deployment = UUID.randomUUID();
    when(admin.models(ID)).thenReturn(List.of(new ProviderCredentialAdminPort.Model(deployment, "m", "chat")));
    when(admin.usages(ID)).thenReturn(
        List.of(new ProviderCredentialAdminPort.Usage("MODERATOR", "principal", deployment, "m", null)));

    assertThat(service.models(ID)).containsExactly(new ProviderCredentialAdminService.RegisteredModel(deployment, "m", "chat"));
    assertThat(service.usages(ID))
        .containsExactly(new ProviderCredentialAdminService.Usage("MODERATOR", "principal", deployment, "m", null));
  }

  @Test
  void theStatusLineSaysWhereKeysLiveAndWhetherTheVaultAnswers() {
    when(secrets.writesToVault()).thenReturn(true);
    when(secrets.vaultReachable()).thenReturn(false);
    assertThat(service.status()).isEqualTo(new ProviderCredentialAdminService.SecretStoreStatus("VAULT", false));

    when(secrets.writesToVault()).thenReturn(false);
    assertThat(service.status()).isEqualTo(new ProviderCredentialAdminService.SecretStoreStatus("LOCAL", true));
  }

  @Test
  void anInvalidConfigurationIsRejectedBeforeSavingTheEdit() {
    when(registry.required("openai-compatible")).thenReturn(adapter);
    stored("openai-compatible", Map.of("baseUrl", "https://api.groq.com/openai/v1"), "ACTIVE", null);
    doThrow(new ProviderException("INVALID_CONFIGURATION", "baseUrl", null)).when(adapter).validate(any());

    assertThatThrownBy(() -> service.update(null, ID, new ProviderCredentialAdminService.CredentialEdit(null, Map.of("baseUrl", "http://inseguro")), WHO))
        .isInstanceOf(ProviderException.class);
    verify(admin, never()).updateDetails(eq(ID), anyString(), any(), any());
  }
}
