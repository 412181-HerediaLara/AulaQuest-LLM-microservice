package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.DeploymentRef;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DeploymentCapabilityServiceTest {
  private static final Instant NOW = Instant.parse("2026-10-22T05:30:00Z");
  private static final String PROVIDER_KEY = "openai-compatible";
  private static final String MODEL_ID = "qwen/qwen3.8-27b";
  private static final long CONTEXT_WINDOW = 131_072L;
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, true, true, true, true, true, false, true, false);

  private ProviderCredentialPort credentials;
  private ProviderSecretStorePort secrets;
  private ProviderCatalogPort registry;
  private ContextBudgetEstimator estimator;
  private DeploymentCapabilityPort deployments;
  private AuditLoggingPort audit;
  private AiProviderAdapter adapter;

  private final UUID credentialId = UUID.randomUUID();
  private final DeploymentRef deployment = new DeploymentRef(UUID.randomUUID(), PROVIDER_KEY,
      MODEL_ID, "provider-managed", credentialId);

  private DeploymentCapabilityService service;

  @BeforeEach
  void setUp() {
    credentials = mock(ProviderCredentialPort.class);
    secrets = mock(ProviderSecretStorePort.class);
    registry = mock(ProviderCatalogPort.class);
    estimator = mock(ContextBudgetEstimator.class);
    deployments = mock(DeploymentCapabilityPort.class);
    adapter = mock(AiProviderAdapter.class);
    audit = mock(AuditLoggingPort.class);
    service = new DeploymentCapabilityService(credentials, secrets, registry, estimator,
        deployments, audit, Clock.fixed(NOW, ZoneId.of("UTC")));
  }

  private void credentialIsActive() {
    var identity = new ProviderCredentialPort.CredentialIdentity(credentialId, PROVIDER_KEY, "key");
    var credentialSecrets = new ProviderCredentialPort.CredentialSecrets(
        new byte[] {1}, new byte[] {2}, "mask");
    var status = new ProviderCredentialPort.CredentialStatus(
        Map.of("baseUrl", "https://api.groq.com/openai/v1"), "ACTIVE", NOW, null, null);
    when(credentials.get(credentialId)).thenReturn(Optional.of(new ProviderCredentialPort.Credential(
        identity, credentialSecrets, status)));
    when(secrets.resolve(any())).thenReturn(Map.of("apiKey", "synthetic"));
    when(registry.required(PROVIDER_KEY)).thenReturn(adapter);
  }

  private void catalogPublishes(Long contextWindow) {
    Map<String, Object> metadata =
        contextWindow == null ? Map.of() : Map.of("context_window_tokens", contextWindow);
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor(MODEL_ID, MODEL_ID, null, CAPABILITIES, metadata)));
  }

  @Test
  void certifiesADeploymentWhoseProviderPublishesTheWindow() {
    credentialIsActive();
    catalogPublishes(CONTEXT_WINDOW);
    when(estimator.tokenizerIdFor(MODEL_ID)).thenReturn("jtokkit:cl100k_base");

    var outcome = service.certifyAll(List.of(deployment));

    assertThat(outcome.certified()).containsExactly(deployment.id());
    assertThat(outcome.skipped()).isEmpty();
    assertThat(outcome.failed()).isEmpty();
    var snapshot = captureSnapshot();
    assertThat(snapshot).doesNotContainKey("kind")
        .containsEntry("context_window_tokens", CONTEXT_WINDOW)
        .containsEntry("tokenizer_id", "jtokkit:cl100k_base")
        .containsEntry("snapshot_version", "deployment-capabilities/1")
        .containsEntry("observed_at", "2026-10-22T05:30:00Z")
        .containsEntry("source", "PROVIDER");
    assertThat(snapshot.get("signature")).isEqualTo(expectedChecksum());
  }

  @Test
  void aSkippedManualSnapshotIsLeftUntouched() {
    credentialIsActive();
    catalogPublishes(null);
    var manual = new DeploymentRef(deployment.id(), PROVIDER_KEY, MODEL_ID, "provider-managed",
        credentialId, "MANUAL");

    var outcome = service.certifyAll(List.of(manual));

    assertThat(outcome.skipped()).containsExactly(manual.id());
    verify(deployments, never()).mergeSnapshot(any(), any());
    verify(deployments, never()).clearSnapshot(any());
    verify(audit, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void theProviderValueReplacesAManualSnapshotWithAuditTrail() {
    credentialIsActive();
    catalogPublishes(CONTEXT_WINDOW);
    when(estimator.tokenizerIdFor(MODEL_ID)).thenReturn("jtokkit:cl100k_base");
    var manual = new DeploymentRef(deployment.id(), PROVIDER_KEY, MODEL_ID, "provider-managed",
        credentialId, "MANUAL");

    var outcome = service.certifyAll(List.of(manual));

    assertThat(outcome.certified()).containsExactly(manual.id());
    assertThat(captureSnapshot()).containsEntry("source", "PROVIDER")
        .containsEntry("context_window_tokens", CONTEXT_WINDOW);
    var actor = ArgumentCaptor.forClass(CallerIdentity.class);
    var details = ArgumentCaptor.forClass(String.class);
    verify(audit).record(eq("DEPLOYMENT_LIMITS_REPLACED_BY_PROVIDER"), eq("MODEL_DEPLOYMENT"),
        eq(manual.id()), actor.capture(), details.capture());
    assertThat(actor.getValue().serviceId()).isEqualTo("llm-service");
    assertThat(actor.getValue().delegatedUserId()).isNotNull();
    assertThat(details.getValue()).contains("\"previous_source\":\"MANUAL\"")
        .contains("\"source\":\"PROVIDER\"").contains("131072");
  }

  @Test
  void aProviderSnapshotRefreshIsNotAudited() {
    credentialIsActive();
    catalogPublishes(CONTEXT_WINDOW);
    when(estimator.tokenizerIdFor(MODEL_ID)).thenReturn("jtokkit:cl100k_base");

    service.certifyAll(List.of(deployment));

    verify(audit, never()).record(any(), any(), any(), any(), any());
  }

  @Test
  void theChecksumIsDeterministicAndIsNotACryptographicSignature() {
    credentialIsActive();
    catalogPublishes(CONTEXT_WINDOW);
    when(estimator.tokenizerIdFor(MODEL_ID)).thenReturn("utf8-codepoint/4");

    service.certifyAll(List.of(deployment));
    service.certifyAll(List.of(deployment));

    var captor = ArgumentCaptor.forClass(Map.class);
    verify(deployments, org.mockito.Mockito.times(2)).mergeSnapshot(eq(deployment.id()),
        captor.capture());
    Object firstChecksum = captor.getAllValues().get(0).get("signature");
    assertThat(firstChecksum).isEqualTo(captor.getAllValues().get(1).get("signature"));
    assertThat(firstChecksum).asString().startsWith("sha256:");
    assertThat(captor.getAllValues().get(0).get("tokenizer_id")).isEqualTo("utf8-codepoint/4");
  }

  @Test
  void aDifferentTokenizerChangesOnlyTheNewCertificationChecksum() {
    credentialIsActive();
    catalogPublishes(CONTEXT_WINDOW);
    when(estimator.tokenizerIdFor(MODEL_ID))
        .thenReturn("jtokkit:cl100k_base", "jtokkit:o200k_base:ordinary");

    service.certifyAll(List.of(deployment));
    service.certifyAll(List.of(deployment));

    var captor = ArgumentCaptor.forClass(Map.class);
    verify(deployments, org.mockito.Mockito.times(2)).mergeSnapshot(eq(deployment.id()), captor.capture());
    var oldSnapshot = captor.getAllValues().get(0);
    var newSnapshot = captor.getAllValues().get(1);
    assertThat(oldSnapshot.get("tokenizer_id")).isEqualTo("jtokkit:cl100k_base");
    assertThat(newSnapshot.get("tokenizer_id")).isEqualTo("jtokkit:o200k_base:ordinary");
    assertThat(newSnapshot.get("signature")).isNotEqualTo(oldSnapshot.get("signature"));
    assertThat(newSnapshot.get("snapshot_version")).isEqualTo(oldSnapshot.get("snapshot_version"));
    assertThat(newSnapshot.get("context_window_tokens")).isEqualTo(oldSnapshot.get("context_window_tokens"));
    assertThat(newSnapshot.get("observed_at")).isEqualTo(oldSnapshot.get("observed_at"));
  }

  @Test
  void discoversTheCatalogOncePerCredential() {
    credentialIsActive();
    catalogPublishes(CONTEXT_WINDOW);
    var sibling = new DeploymentRef(UUID.randomUUID(), PROVIDER_KEY, "openai/gpt-oss-120b",
        "provider-managed", credentialId);
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor(MODEL_ID, MODEL_ID, null, CAPABILITIES,
            Map.of("context_window_tokens", CONTEXT_WINDOW)),
        new ModelDescriptor("openai/gpt-oss-120b", "gpt-oss", null, CAPABILITIES,
            Map.of("context_window_tokens", 65_536L))));

    var outcome = service.certifyAll(List.of(deployment, sibling));

    assertThat(outcome.certified()).containsExactly(deployment.id(), sibling.id());
    verify(adapter, org.mockito.Mockito.times(1)).discoverModels(any());
  }

  @Test
  void skipsAProviderThatDoesNotPublishTheWindow() {
    credentialIsActive();
    catalogPublishes(null);

    var outcome = service.certifyAll(List.of(deployment));

    assertThat(outcome.certified()).isEmpty();
    assertThat(outcome.skipped()).containsExactly(deployment.id());
    assertThat(outcome.failed()).isEmpty();
    verify(deployments, never()).mergeSnapshot(any(), any());
  }

  @Test
  void skipsAModelMissingFromTheCatalog() {
    credentialIsActive();
    when(adapter.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("another-model", "another", null, CAPABILITIES,
            Map.of("context_window_tokens", CONTEXT_WINDOW))));

    assertThat(service.certifyAll(List.of(deployment)).skipped())
        .containsExactly(deployment.id());
    verify(deployments, never()).mergeSnapshot(any(), any());
  }

  @Test
  void isolatesAProviderFailureToItsOwnDeployment() {
    credentialIsActive();
    catalogPublishes(CONTEXT_WINDOW);
    var brokenCredential = UUID.randomUUID();
    var broken = new DeploymentRef(UUID.randomUUID(), PROVIDER_KEY, MODEL_ID, "v1",
        brokenCredential);
    when(credentials.get(brokenCredential)).thenReturn(Optional.empty());

    var outcome = service.certifyAll(List.of(broken, deployment));

    assertThat(outcome.certified()).containsExactly(deployment.id());
    assertThat(outcome.failed()).singleElement().satisfies(failure -> {
      assertThat(failure.deploymentId()).isEqualTo(broken.id());
      assertThat(failure.providerKey()).isEqualTo(PROVIDER_KEY);
      assertThat(failure.error()).isInstanceOf(IllegalStateException.class);
    });
  }

  @Test
  void reportsAProviderExceptionWithoutSilencingIt() {
    credentialIsActive();
    when(adapter.discoverModels(any())).thenThrow(new ProviderException(
        "MODEL_DISCOVERY_FAILED", "No se pudieron descubrir modelos", null));

    var outcome = service.certifyAll(List.of(deployment));

    assertThat(outcome.failed()).singleElement()
        .satisfies(failure -> assertThat(failure.error()).isInstanceOf(ProviderException.class));
    verify(deployments, never()).mergeSnapshot(any(), any());
  }

  @Test
  void reportsAPersistenceFailure() {
    credentialIsActive();
    catalogPublishes(CONTEXT_WINDOW);
    when(estimator.tokenizerIdFor(MODEL_ID)).thenReturn("utf8-codepoint/4");
    org.mockito.Mockito.doThrow(new IllegalStateException("db down"))
        .when(deployments).mergeSnapshot(any(), any());

    var outcome = service.certifyAll(List.of(deployment));

    assertThat(outcome.failed()).singleElement();
  }

  private Map<String, Object> captureSnapshot() {
    var captor = ArgumentCaptor.forClass(Map.class);
    verify(deployments).mergeSnapshot(eq(deployment.id()), captor.capture());
    @SuppressWarnings("unchecked")
    Map<String, Object> snapshot = captor.getValue();
    return snapshot;
  }

  private String expectedChecksum() {
    String payload = String.join("\n",
        "deployment-capabilities/1",
        deployment.id().toString(),
        PROVIDER_KEY,
        MODEL_ID,
        "provider-managed",
        Long.toString(CONTEXT_WINDOW),
        "jtokkit:cl100k_base",
        NOW.toString());
    try {
      return "sha256:" + HexFormat.of().formatHex(
          MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }
}
