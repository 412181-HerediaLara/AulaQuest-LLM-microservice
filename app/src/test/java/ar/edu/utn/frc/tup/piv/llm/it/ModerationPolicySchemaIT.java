package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** MOD-H10a (H10a-T02) contra la base real: lo que la migración V95 garantiza por sí sola. */
class ModerationPolicySchemaIT extends AbstractIntegrationIT {
  private static final String INSERT_VERSION =
      "insert into llm.moderation_policy_versions (organization_id, version, policy_hash, corpus_policy,"
          + " provider_thresholds, provider_categories, category_map, golden_version, parent_version,"
          + " reason, actor) values ('a0000000-0000-4000-8000-000000000001', ?, repeat('a', 64), '{\"insult\":\"MEDIA\"}'::jsonb,"
          + " '{\"omni-moderation\":{\"media\":0.86,\"alta\":0.92}}'::jsonb,"
          + " '{\"llama-guard\":{\"THREAT\":\"ALTA\"}}'::jsonb, '{\"insult\":\"INSULT\"}'::jsonb,"
          + " 1, ?, ?, ?)";
  private static final String INSERT_ACTIVATION =
      "insert into llm.moderation_policy_activations (organization_id, policy_version, previous_version,"
          + " action, actor, reason, exception_reason, idempotency_key)"
          + " values ('a0000000-0000-4000-8000-000000000001', ?, ?, ?, ?, ?, ?, ?)";

  @BeforeEach
  void aGoldenVersionToPairWith() {
    jdbc.update(
        "insert into llm.moderation_golden_versions (organization_id, version, labels_hash, reason, case_count)"
            + " values ('a0000000-0000-4000-8000-000000000001', 1, repeat('g', 64), 'it', 0)"
            + " on conflict (organization_id, version) do nothing");
  }

  private int newVersion() {
    int version = ThreadLocalRandom.current().nextInt(1_000, 2_000_000_000);
    jdbc.update(INSERT_VERSION, version, null, "primera", UUID.randomUUID());
    return version;
  }

  private void activate(int version, Integer previous, String action, String key) {
    jdbc.update(
        INSERT_ACTIVATION, version, previous, action, UUID.randomUUID(), "motivo", null, key);
  }

  private Integer activeVersion() {
    return jdbc.queryForObject(
        "select policy_version from llm.moderation_policy_activations order by seq desc limit 1",
        Integer.class);
  }

  @Test
  void aVersionKeepsTheThreeMapsAndIsPairedWithAGoldenVersion() {
    int version = newVersion();

    assertThat(
            jdbc.queryForObject(
                "select category_map->>'insult' from llm.moderation_policy_versions where"
                    + " version = ?",
                String.class,
                version))
        .isEqualTo("INSULT");
    assertThatThrownBy(
            () -> jdbc.update(INSERT_VERSION.replace(" 1, ?, ?, ?)", " 987654, ?, ?, ?)"),
                version + 1, null, "huérfana", UUID.randomUUID()))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void aVersionNeedsAnActorAReasonAndAPositiveNumber() {
    assertThatThrownBy(() -> jdbc.update(INSERT_VERSION, 0, null, "motivo", UUID.randomUUID()))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(INSERT_VERSION, 3_000_000, null, "   ", UUID.randomUUID()))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(INSERT_VERSION, 3_000_001, null, "motivo", null))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void aStoredVersionCannotBeChangedOrDeleted() {
    int version = newVersion();

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update llm.moderation_policy_versions set reason = 'x' where version = ?",
                    version))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "delete from llm.moderation_policy_versions where version = ?", version))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void theActivePolicyIsTheLastActivationAndARollbackIsAnotherRow() {
    int first = newVersion();
    int second = newVersion();

    activate(first, null, "ACTIVATE", null);
    activate(second, first, "ACTIVATE", null);
    assertThat(activeVersion()).isEqualTo(second);

    activate(first, second, "ROLLBACK", null);

    assertThat(activeVersion()).isEqualTo(first);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.moderation_policy_activations where policy_version in"
                    + " (?, ?)",
                Integer.class,
                first,
                second))
        .isEqualTo(3);
  }

  @Test
  void aRollbackNeedsThePreviousVersionAndNoActivationRepeatsTheSameOne() {
    int version = newVersion();

    assertThatThrownBy(() -> activate(version, null, "ROLLBACK", null))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> activate(version, version, "ACTIVATE", null))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> activate(version, null, "OTHER", null))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void theSameIdempotencyKeyCannotActivateTwice() {
    int version = newVersion();
    String key = "act-" + UUID.randomUUID();

    activate(version, null, "ACTIVATE", key);

    assertThatThrownBy(() -> activate(version, null, "ACTIVATE", key))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void anActivationNeedsAReasonAndAnExceptionReasonCannotBeBlank() {
    int version = newVersion();

    assertThatThrownBy(
            () ->
                jdbc.update(
                    INSERT_ACTIVATION, version, null, "ACTIVATE", UUID.randomUUID(), " ", null,
                    null))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    INSERT_ACTIVATION, version, null, "ACTIVATE", UUID.randomUUID(), "motivo", "  ",
                    null))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void anActivationCannotBeChangedOrDeleted() {
    int version = newVersion();
    String key = "append-" + UUID.randomUUID();
    activate(version, null, "ACTIVATE", key);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update llm.moderation_policy_activations set reason = 'x' where"
                        + " idempotency_key = ?",
                    key))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "delete from llm.moderation_policy_activations where idempotency_key = ?", key))
        .isInstanceOf(DataAccessException.class);
  }
}
