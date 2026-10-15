package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcProviderCapabilityAdapter;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** PostgreSQL integration coverage for deployment capability metadata. */
class ProviderCapabilityJdbcAdapterIT extends AbstractIntegrationIT {
  @Autowired JdbcTemplate jdbc;
  @Autowired JdbcProviderCapabilityAdapter adapter;

  @Test
  void readsCertifiedCapabilitiesFromDeployment() {
    UUID deploymentId = insertDeployment(
        "{\"context_window_tokens\":32768,\"tokenizer_id\":\"tokenizer-v2\","
            + "\"snapshot_version\":\"snapshot-4\",\"signature\":\"signed-value\","
            + "\"observed_at\":\"2026-10-08T12:30:00Z\"}");

    var snapshot = adapter.findByDeployment(deploymentId).orElseThrow();

    assertThat(snapshot.deploymentId()).isEqualTo(deploymentId);
    assertThat(snapshot.deploymentVersion()).isEqualTo("model-version-7");
    assertThat(snapshot.contextWindowTokens()).isEqualTo(32768);
    assertThat(snapshot.tokenizerId()).isEqualTo("tokenizer-v2");
    assertThat(snapshot.snapshotVersion()).isEqualTo("snapshot-4");
    assertThat(snapshot.signature()).isEqualTo("signed-value");
    assertThat(snapshot.observedAt()).isEqualTo(Instant.parse("2026-10-08T12:30:00Z"));
  }

  @Test
  void omitsDeploymentWithDefaultEmptyCapabilities() {
    UUID deploymentId = insertDeployment("{}");

    assertThat(adapter.findByDeployment(deploymentId)).isEmpty();
  }

  @Test
  void omitsUnknownDeployment() {
    assertThat(adapter.findByDeployment(UUID.randomUUID())).isEmpty();
  }

  private UUID insertDeployment(String capabilities) {
    UUID adapterId = UUID.randomUUID();
    UUID deploymentId = UUID.randomUUID();
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?, ?, ?)",
        adapterId, "capability-it-" + adapterId, UUID.randomUUID());
    jdbc.update("insert into llm.model_deployments "
            + "(id, adapter_id, model_id, model_version, provider_key, capabilities) "
            + "values (?, ?, ?, ?, ?, ?::jsonb)",
        deploymentId, adapterId, "model-" + deploymentId, "model-version-7",
        "capability-it", capabilities);
    return deploymentId;
  }
}
