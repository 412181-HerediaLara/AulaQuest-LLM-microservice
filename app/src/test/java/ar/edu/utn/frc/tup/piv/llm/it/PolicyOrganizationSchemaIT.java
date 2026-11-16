package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** Punto 6 del PR 3: cada organización tiene sus propias políticas, con las mismas claves. */
class PolicyOrganizationSchemaIT extends AbstractIntegrationIT {

  private final UUID orgA = UUID.randomUUID();
  private final UUID orgB = UUID.randomUUID();

  @org.junit.jupiter.api.AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.moderation_corpus_cases where organization_id in (?, ?)", orgA, orgB);
    jdbc.update("delete from llm.deferred_evaluation_policies where organization_id in (?, ?)", orgA, orgB);
    jdbc.update("delete from llm.moderation_retention_policies where organization_id in (?, ?)", orgA, orgB);
    jdbc.update("delete from llm.rag_support_settings where organization_id in (?, ?)", orgA, orgB);
  }

  private void golden(UUID org, int version, Integer parent) {
    jdbc.update(
        "insert into llm.moderation_golden_versions (organization_id, version, labels_hash, parent_version,"
            + " reason, actor, case_count) values (?, ?, repeat('g', 64), ?, 'it', ?, 0)",
        org, version, parent, version == 1 ? null : UUID.randomUUID());
  }

  private void policy(UUID org, int version, int golden) {
    jdbc.update(
        "insert into llm.moderation_policy_versions (organization_id, version, policy_hash, corpus_policy,"
            + " provider_thresholds, provider_categories, category_map, golden_version, reason, actor)"
            + " values (?, ?, repeat('a', 64), '{}'::jsonb, '{}'::jsonb, '{}'::jsonb, '{}'::jsonb, ?, 'it', ?)",
        org, version, golden, UUID.randomUUID());
  }

  @Test
  void bothOrganizationsHaveTheirOwnGoldenAndPolicyVersionOne() {
    golden(orgA, 1, null);
    golden(orgB, 1, null);
    policy(orgA, 1, 1);
    policy(orgB, 1, 1);
    jdbc.update("insert into llm.moderation_policy_activations (organization_id, policy_version, action,"
        + " actor, reason, idempotency_key) values (?, 1, 'ACTIVATE', ?, 'it', 'same-key')", orgA, UUID.randomUUID());
    jdbc.update("insert into llm.moderation_policy_activations (organization_id, policy_version, action,"
        + " actor, reason, idempotency_key) values (?, 1, 'ACTIVATE', ?, 'it', 'same-key')", orgB, UUID.randomUUID());

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.moderation_policy_activations where idempotency_key='same-key'"
            + " and organization_id in (?, ?)", Integer.class, orgA, orgB)).isEqualTo(2);
  }

  @Test
  void aPolicyCannotPointToAnotherOrganizationsGolden() {
    golden(orgA, 1, null);
    assertThatThrownBy(() -> policy(orgB, 1, 1)).isInstanceOf(DataAccessException.class);
  }

  @Test
  void bothOrganizationsKeepTheirOwnCorpusCaseAndSettings() {
    String insertCase = "insert into llm.moderation_corpus_cases (organization_id, case_ref, dataset, candidate,"
        + " candidate_normalized, category, expected_severity, expected_block)"
        + " values (?, 'c-1', 'CALIBRATION', 'x', 'x', 'insult', 'BAJA', false)";
    jdbc.update(insertCase, orgA);
    jdbc.update(insertCase, orgB);
    assertThatThrownBy(() -> jdbc.update(insertCase, orgA)).isInstanceOf(DataAccessException.class);

    String insertSettings = "insert into llm.rag_support_settings (organization_id, min_score, top_k, min_chunks)"
        + " values (?, 0.5, 8, 1)";
    jdbc.update(insertSettings, orgA);
    jdbc.update(insertSettings, orgB);
    assertThatThrownBy(() -> jdbc.update(insertSettings, orgA)).isInstanceOf(DataAccessException.class);
  }

  @Test
  void bothOrganizationsMayHaveACurrentDeferredPolicyAndRetentionRule() {
    String deferred = "insert into llm.deferred_evaluation_policies (organization_id, evaluation_kind, reason)"
        + " values (?, 'AI_USAGE', 'it')";
    jdbc.update(deferred, orgA);
    jdbc.update(deferred, orgB);
    assertThatThrownBy(() -> jdbc.update(deferred, orgA)).isInstanceOf(DataAccessException.class);

    String retention = "insert into llm.moderation_retention_policies (organization_id, incident_type, retention_days)"
        + " values (?, 'DEFAULT', 10)";
    jdbc.update(retention, orgA);
    jdbc.update(retention, orgB);
  }
}
