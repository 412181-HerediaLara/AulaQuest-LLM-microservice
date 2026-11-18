package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.DeploymentRef;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.StoredDeployment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DeploymentCapabilityLimitsServiceTest {
  private static final Instant NOW = Instant.parse("2026-11-18T12:00:00Z");
  private static final String PROVIDER_KEY = "openai-compatible";
  private static final String MODEL_ID = "glm-5";
  private static final String TOKENIZER = "utf8-codepoint/4";
  private static final String REASON = "OpenCode Go no publica la ventana; fuente: ficha del modelo";
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, true, false);

  private final UUID credentialId = UUID.randomUUID();
  private final UUID admin = UUID.randomUUID();
  private final CallerIdentity actor = CallerIdentity.ofUser(admin, "req-1", "00-trace-01-01");
  private final DeploymentRef deployment = new DeploymentRef(UUID.randomUUID(), PROVIDER_KEY,
      MODEL_ID, "provider-managed", credentialId);

  private ProviderCredentialPort credentials;
  private ProviderSecretStorePort secrets;
  private ProviderCatalogPort registry;
  private ContextBudgetEstimator estimator;
  private DeploymentCapabilityPort port;
  private AuditLoggingPort audit;
  private AiProviderAdapter adapter;
  private DeploymentCapabilityLimitsService service;

  @BeforeEach
  void setUp() {
    credentials = mock(ProviderCredentialPort.class);
    secrets = mock(ProviderSecretStorePort.class);
    registry = mock(ProviderCatalogPort.class);
    estimator = mock(ContextBudgetEstimator.class);
    port = mock(DeploymentCapabilityPort.class);
    audit = mock(AuditLoggingPort.class);
    adapter = mock(AiProviderAdapter.class);
    service = new DeploymentCapabilityLimitsService(credentials, secrets, registry, estimator,
        port, audit, Clock.fixed(NOW, ZoneId.of("UTC")));
    when(credentials.inRequestOrganization(credentialId)).thenReturn(true);
    when(estimator.supportedTokenizerIds()).thenReturn(Set.of(TOKENIZER, "jtokkit:cl100k_base"));
    when(port.find(credentialId, deployment.id()))
        .thenReturn(Optional.of(new StoredDeployment(deployment, new HashMap<>(Map.of("kind", "chat")))));
    var identity = new ProviderCredentialPort.CredentialIdentity(credentialId, PROVIDER_KEY, "key");
    var credentialSecrets = new ProviderCredentialPort.CredentialSecrets(
        new byte[] {1}, new byte[] {2}, "mask");
    var status = new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", NOW, null, null);
    when(credentials.get(credentialId)).thenReturn(Optional.of(
        new ProviderCredentialPort.Credential(identity, credentialSecrets, status)));
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic"));
    when(registry.required(PROVIDER_KEY)).thenReturn(adapter);
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor(MODEL_ID, MODEL_ID, null, CAPABILITIES, Map.of())));
  }

  private DeploymentCapabilityLimitsService.Declaration declaration() {
    return new DeploymentCapabilityLimitsService.Declaration(204_800L, TOKENIZER, REASON);
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> mergedSnapshot() {
    var captor = ArgumentCaptor.forClass(Map.class);
    verify(port).mergeSnapshot(eq(deployment.id()), captor.capture());
    return captor.getValue();
  }

  @Test
  void declaresTheLimitsWithTheWorkerSnapshotFormatAndTheManualProvenance() {
    var saved = service.declare(credentialId, deployment.id(), declaration(), actor);

    var snapshot = mergedSnapshot();
    assertThat(snapshot).containsEntry("context_window_tokens", 204_800L)
        .containsEntry("tokenizer_id", TOKENIZER)
        .containsEntry("snapshot_version", "deployment-capabilities/1")
        .containsEntry("observed_at", NOW.toString())
        .containsEntry("source", "MANUAL")
        .containsEntry("declared_by_user_id", admin.toString())
        .containsEntry("reason", REASON);
    assertThat(snapshot.get("signature").toString()).startsWith("sha256:");
    assertThat(saved.contextWindowTokens()).isEqualTo(204_800L);
    assertThat(saved.source()).isEqualTo("MANUAL");
    assertThat(saved.declaredByUserId()).isEqualTo(admin);
    assertThat(saved.signature()).isEqualTo(snapshot.get("signature"));
  }

  @Test
  void theSignatureIsTheOneTheWorkerWouldComputeForTheSameInputs() {
    service.declare(credentialId, deployment.id(), declaration(), actor);

    var expected = DeploymentCapabilityService.snapshot(deployment, 204_800L, TOKENIZER, NOW,
        "PROVIDER");
    assertThat(mergedSnapshot().get("signature")).isEqualTo(expected.get("signature"));
  }

  @Test
  void recordsAnAuditEventWithTheActorTheWindowAndTheReason() {
    service.declare(credentialId, deployment.id(), declaration(), actor);

    var details = ArgumentCaptor.forClass(String.class);
    verify(audit).record(eq("DEPLOYMENT_LIMITS_DECLARED"), eq("MODEL_DEPLOYMENT"),
        eq(deployment.id()), eq(actor), details.capture());
    assertThat(details.getValue()).contains("\"context_window_tokens\":204800")
        .contains("\"model_id\":\"glm-5\"").contains(REASON);
  }

  @Test
  void trimsTheReasonBeforeStoringIt() {
    service.declare(credentialId, deployment.id(),
        new DeploymentCapabilityLimitsService.Declaration(204_800L, TOKENIZER, "  " + REASON + "  "), actor);

    assertThat(mergedSnapshot()).containsEntry("reason", REASON);
  }

  @Test
  void aManualDeclarationCanBeUpdated() {
    when(port.find(credentialId, deployment.id())).thenReturn(Optional.of(new StoredDeployment(
        deployment, new HashMap<>(Map.of("context_window_tokens", 8192, "source", "MANUAL")))));

    service.declare(credentialId, deployment.id(), declaration(), actor);

    assertThat(mergedSnapshot()).containsEntry("context_window_tokens", 204_800L);
  }

  @Test
  void refusesToOverwriteWhatTheProviderCatalogPublishes() {
    when(adapter.discoverModels(any())).thenReturn(List.of(new ModelDescriptor(MODEL_ID, MODEL_ID,
        null, CAPABILITIES, Map.of("context_window_tokens", 131_072L))));

    assertThatThrownBy(() -> service.declare(credentialId, deployment.id(), declaration(), actor))
        .isInstanceOfSatisfying(CalibrationConflictException.class,
            conflict -> assertThat(conflict.code()).isEqualTo("PROVIDER_LIMITS_PUBLISHED"));
    verify(port, never()).mergeSnapshot(any(), any());
    verify(audit, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void refusesToOverwriteASnapshotTheProviderAlreadyCertified() {
    when(port.find(credentialId, deployment.id())).thenReturn(Optional.of(new StoredDeployment(
        deployment, new HashMap<>(Map.of("context_window_tokens", 131_072, "source", "PROVIDER")))));

    assertThatThrownBy(() -> service.declare(credentialId, deployment.id(), declaration(), actor))
        .isInstanceOf(CalibrationConflictException.class);
    verify(port, never()).mergeSnapshot(any(), any());
  }

  @Test
  void aLegacySnapshotWithoutSourceCountsAsCertifiedByTheProvider() {
    when(port.find(credentialId, deployment.id())).thenReturn(Optional.of(new StoredDeployment(
        deployment, new HashMap<>(Map.of("context_window_tokens", 131_072)))));

    assertThatThrownBy(() -> service.declare(credentialId, deployment.id(), declaration(), actor))
        .isInstanceOf(CalibrationConflictException.class);
  }

  @Test
  void proceedsWhenTheCatalogCannotBeConsultedBecauseTheWorkerWillReplaceTheValueLater() {
    when(adapter.discoverModels(any())).thenThrow(new IllegalStateException("catalog down"));

    service.declare(credentialId, deployment.id(), declaration(), actor);

    assertThat(mergedSnapshot()).containsEntry("source", "MANUAL");
  }

  @Test
  void proceedsWhenTheCredentialIsNotActiveSoTheCatalogCannotBeAsked() {
    when(credentials.get(credentialId)).thenReturn(Optional.empty());

    service.declare(credentialId, deployment.id(), declaration(), actor);

    verify(adapter, never()).discoverModels(any());
    assertThat(mergedSnapshot()).containsEntry("source", "MANUAL");
  }

  @Test
  void rejectsAWindowOutsideTheAllowedRange() {
    for (long window : new long[] {1023L, 0L, -1L, 10_000_001L}) {
      assertThatThrownBy(() -> service.declare(credentialId, deployment.id(),
          new DeploymentCapabilityLimitsService.Declaration(window, TOKENIZER, REASON), actor))
          .isInstanceOf(CodedException.class);
    }
    service.declare(credentialId, deployment.id(),
        new DeploymentCapabilityLimitsService.Declaration(1024L, TOKENIZER, REASON), actor);
    verify(port).mergeSnapshot(any(), any());
  }

  @Test
  void rejectsATokenizerTheEstimatorDoesNotSupport() {
    assertThatThrownBy(() -> service.declare(credentialId, deployment.id(),
        new DeploymentCapabilityLimitsService.Declaration(204_800L, "tiktoken:made-up", REASON), actor))
        .isInstanceOf(CodedException.class).hasMessageContaining("tokenizer_id");
    assertThatThrownBy(() -> service.declare(credentialId, deployment.id(),
        new DeploymentCapabilityLimitsService.Declaration(204_800L, null, REASON), actor))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void rejectsAMissingShortOrLongReason() {
    for (String reason : new String[] {null, "", "          ", "corto", "x".repeat(501)}) {
      assertThatThrownBy(() -> service.declare(credentialId, deployment.id(),
          new DeploymentCapabilityLimitsService.Declaration(204_800L, TOKENIZER, reason), actor))
          .isInstanceOf(CodedException.class);
    }
    verify(port, never()).mergeSnapshot(any(), any());
  }

  @Test
  void aDeploymentOfAnotherOrganizationAnswersLikeAMissingOne() {
    when(credentials.inRequestOrganization(credentialId)).thenReturn(false);

    assertThatThrownBy(() -> service.declare(credentialId, deployment.id(), declaration(), actor))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.clear(credentialId, deployment.id(), actor))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(port, never()).find(any(), any());
  }

  @Test
  void aMissingOrForeignDeploymentIsNotFound() {
    UUID other = UUID.randomUUID();
    when(port.find(credentialId, other)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.declare(credentialId, other, declaration(), actor))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(port, never()).mergeSnapshot(any(), any());
  }

  @Test
  void clearsAManualDeclarationAndAuditsIt() {
    when(port.find(credentialId, deployment.id())).thenReturn(Optional.of(new StoredDeployment(
        deployment, new HashMap<>(Map.of("context_window_tokens", 204_800, "source", "MANUAL",
            "tokenizer_id", TOKENIZER, "reason", REASON)))));

    service.clear(credentialId, deployment.id(), actor);

    verify(port).clearSnapshot(deployment.id());
    verify(audit).record(eq("DEPLOYMENT_LIMITS_CLEARED"), eq("MODEL_DEPLOYMENT"),
        eq(deployment.id()), eq(actor), any());
  }

  @Test
  void clearingWhatIsNotCertifiedDoesNothing() {
    service.clear(credentialId, deployment.id(), actor);

    verify(port, never()).clearSnapshot(any());
    verify(audit, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void clearingWhatTheProviderCertifiedIsAConflict() {
    when(port.find(credentialId, deployment.id())).thenReturn(Optional.of(new StoredDeployment(
        deployment, new HashMap<>(Map.of("context_window_tokens", 131_072, "source", "PROVIDER")))));

    assertThatThrownBy(() -> service.clear(credentialId, deployment.id(), actor))
        .isInstanceOf(CalibrationConflictException.class);
    verify(port, never()).clearSnapshot(any());
  }
}
