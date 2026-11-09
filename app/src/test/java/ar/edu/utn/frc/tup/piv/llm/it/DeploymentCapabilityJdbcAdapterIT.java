package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcDeploymentCapabilityAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcProviderCapabilityAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.tokenizer.JtokkitContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.DeploymentRef;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillContextBudgetService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** PostgreSQL integration coverage for the certified capability snapshot writer. */
class DeploymentCapabilityJdbcAdapterIT extends AbstractIntegrationIT {
  /** Wide enough to see our rows despite other ITs sharing the database. */
  private static final int SCAN_LIMIT = 1_000;
  /** Nada es "viejo" para los tests que sólo miran snapshots ausentes. */
  private static final Instant NEVER_STALE = Instant.EPOCH;

  @Autowired JdbcDeploymentCapabilityAdapter adapter;
  @Autowired JdbcProviderCapabilityAdapter reader;
  @Autowired ProviderCredentialRepository credentials;

  @Test
  void mergesTheSnapshotPreservingOtherKeysAndTheDeploymentVersion() {
    UUID credentialId = credential("ACTIVE");
    UUID deploymentId = deployment(credentialId, "chat", "{\"kind\":\"chat\",\"legacy\":\"kept\"}",
        "provider-managed", null);

    adapter.mergeSnapshot(deploymentId, snapshot(131_072L));

    assertThat(reader.findByDeployment(deploymentId)).get().satisfies(capability -> {
      assertThat(capability.contextWindowTokens()).isEqualTo(131_072L);
      assertThat(capability.tokenizerId()).isEqualTo("utf8-codepoint/4");
      assertThat(capability.snapshotVersion()).isEqualTo("deployment-capabilities/1");
      assertThat(capability.observedAt()).isEqualTo(Instant.parse("2026-10-22T05:30:00Z"));
    });
    var stored = credentials.deployment(deploymentId).orElseThrow();
    assertThat(stored.capabilities())
        .containsEntry("kind", "chat")
        .containsEntry("legacy", "kept")
        .containsEntry("context_window_tokens", "131072")
        .containsEntry("tokenizer_id", "utf8-codepoint/4");
    assertThat(jdbc.queryForObject(
        "select model_version from llm.model_deployments where id=?", String.class, deploymentId))
        .isEqualTo("provider-managed");
  }

  @Test
  void readingLegacyTokenizersAndEstimatingDoesNotRewriteOrInvalidateSnapshots() {
    for (String tokenizer : List.of("jtokkit:cl100k_base", "utf8-bytes/conservative")) {
      UUID id = deployment(credential("ACTIVE"), "chat", "{}", "provider-managed", null);
      var legacy = new java.util.HashMap<>(snapshot(131_072L));
      legacy.put("tokenizer_id", tokenizer);
      adapter.mergeSnapshot(id, legacy);
      String before = jdbc.queryForObject(
          "select capabilities::text from llm.model_deployments where id=?", String.class, id);

      var capability = reader.findByDeployment(id).orElseThrow();
      var budget = new SkillContextBudgetService(new JtokkitContextBudgetEstimator(), 8192)
          .estimate("openai/gpt-oss-120b", Map.of("skills", "hello world ".repeat(1000)));

      assertThat(capability.tokenizerId()).isEqualTo(tokenizer);
      assertThat(budget.withinLimit()).isTrue();
      assertThat(budget.exactTokenizer()).isFalse();
      assertThat(adapter.findUncertified(SCAN_LIMIT, Set.of(), NEVER_STALE))
          .extracting(DeploymentRef::id).doesNotContain(id);
      assertThat(jdbc.queryForObject(
          "select capabilities::text from llm.model_deployments where id=?", String.class, id))
          .isEqualTo(before);
    }
  }

  @Test
  void listsOnlyChatDeploymentsOfActiveCredentialsWithoutAUsableSnapshot() {
    UUID active = credential("ACTIVE");
    UUID disabled = credential("DISABLED");
    UUID candidate = deployment(active, "chat", "{\"kind\":\"chat\"}", "v1", null);
    UUID embedding = deployment(active, "embedding", "{\"kind\":\"embedding\"}", "v1", null);
    UUID archived = deployment(active, "chat", "{\"kind\":\"chat\"}", "v1", Instant.now());
    UUID inactive = deployment(disabled, "chat", "{\"kind\":\"chat\"}", "v1", null);
    UUID blankVersion = deployment(active, "chat", "{\"kind\":\"chat\"}", " ", null);
    UUID certified = deployment(active, "chat", "{\"kind\":\"chat\"}", "v1", null);
    adapter.mergeSnapshot(certified, snapshot(32_768L));
    UUID corrupt = deployment(active, "chat",
        "{\"kind\":\"chat\",\"context_window_tokens\":\"many\",\"tokenizer_id\":\"\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:x\","
            + "\"observed_at\":\"2026-10-22T05:30:00Z\"}", "v1", null);

    var uncertified = adapter.findUncertified(SCAN_LIMIT, Set.of(), NEVER_STALE);

    assertThat(uncertified).extracting(DeploymentRef::id)
        .contains(candidate, corrupt)
        .doesNotContain(embedding, archived, inactive, blankVersion, certified);
  }

  @Test
  void excludesDeploymentsThatAreUnderBackoff() {
    UUID credentialId = credential("ACTIVE");
    UUID underBackoff = deployment(credentialId, "chat", "{\"kind\":\"chat\"}", "v1", null);
    UUID eligible = deployment(credentialId, "chat", "{\"kind\":\"chat\"}", "v1", null);

    var uncertified = adapter.findUncertified(SCAN_LIMIT, Set.of(underBackoff), NEVER_STALE);

    assertThat(uncertified).extracting(DeploymentRef::id)
        .contains(eligible)
        .doesNotContain(underBackoff);
  }

  @Test
  void reCertifiesASnapshotOlderThanTheStaleLimit() {
    UUID credentialId = credential("ACTIVE");
    UUID deploymentId = deployment(credentialId, "chat", "{\"kind\":\"chat\"}", "v1", null);
    adapter.mergeSnapshot(deploymentId, snapshot(32_768L));

    assertThat(adapter.findUncertified(SCAN_LIMIT, Set.of(), NEVER_STALE))
        .extracting(DeploymentRef::id)
        .doesNotContain(deploymentId);
    assertThat(adapter.findUncertified(SCAN_LIMIT, Set.of(),
        Instant.parse("2026-10-23T05:30:00Z")))
        .extracting(DeploymentRef::id)
        .contains(deploymentId);
  }

  @Test
  void aBlankOrNegativeWindowIsNotACertifiedSnapshot() {
    UUID credentialId = credential("ACTIVE");
    UUID zero = deployment(credentialId, "chat", "{\"kind\":\"chat\",\"context_window_tokens\":0,"
        + "\"tokenizer_id\":\"utf8-codepoint/4\","
        + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:x\","
        + "\"observed_at\":\"2026-10-22T05:30:00Z\"}", "v1", null);

    assertThat(adapter.findUncertified(SCAN_LIMIT, Set.of(), NEVER_STALE))
        .extracting(DeploymentRef::id)
        .contains(zero);
    assertThat(reader.findByDeployment(zero)).isEmpty();
  }

  private Map<String, Object> snapshot(long contextWindow) {
    return Map.of(
        "kind", "chat",
        "context_window_tokens", contextWindow,
        "tokenizer_id", "utf8-codepoint/4",
        "snapshot_version", "deployment-capabilities/1",
        "signature", "sha256:" + "0".repeat(64),
        "observed_at", "2026-10-22T05:30:00Z");
  }

  private UUID credential(String state) {
    UUID id = UUID.randomUUID();
    var encrypted = crypto.encrypt("{}");
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name,"
            + " public_configuration, encrypted_secrets, secret_nonce, secret_mask,"
            + " created_by_user_id, state) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?,"
            + " cast(? as llm.provider_credential_state))",
        id, "capability-it-" + id, encrypted.value(), encrypted.nonce(), TEACHER, state);
    return id;
  }

  private UUID deployment(UUID credentialId, String kind, String capabilities,
      String modelVersion, Instant archivedAt) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key,"
            + " adapter_version, model_id, model_version, capabilities, evaluator_state,"
            + " candidate_archived_at) values (?, ?, 'fake', '1', ?, ?, cast(? as jsonb),"
            + " 'CANDIDATE', ?)",
        id, credentialId, "capability-it-" + id, modelVersion, capabilities,
        archivedAt == null ? null : java.sql.Timestamp.from(archivedAt));
    return id;
  }

  @Test
  void theSameSnapshotIsIdempotent() {
    UUID credentialId = credential("ACTIVE");
    UUID deploymentId = deployment(credentialId, "chat", "{}", "v1", null);
    Map<String, Object> snapshot = snapshot(8_192L);

    adapter.mergeSnapshot(deploymentId, snapshot);
    adapter.mergeSnapshot(deploymentId, snapshot);

    assertThat(reader.findByDeployment(deploymentId)).get()
        .satisfies(capability -> assertThat(capability.contextWindowTokens()).isEqualTo(8_192L));
    List<Map<String, Object>> rows = jdbc.queryForList(
        "select capabilities from llm.model_deployments where id=?", deploymentId);
    assertThat(rows).hasSize(1);
  }
}
