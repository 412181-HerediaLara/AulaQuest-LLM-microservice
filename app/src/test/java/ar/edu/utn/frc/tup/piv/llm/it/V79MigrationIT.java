package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Verifies V113 schema checks and its FK to the existing profile snapshot. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V79MigrationIT extends AbstractIntegrationIT {
  @Test
  void createsHashOnlyEvidenceAndRejectsInvalidRows() {
    assertThat(tableExists("model_invocation_evidence")).isTrue();
    assertThat(indexExists("model_invocation_evidence_invocation_uq")).isTrue();
    assertThat(indexExists("model_invocation_evidence_course_time_idx")).isTrue();
    assertThat(indexExists("model_invocation_evidence_profile_idx")).isTrue();

    UUID course = UUID.randomUUID();
    UUID snapshot = UUID.randomUUID();
    UUID invocation = UUID.randomUUID();
    jdbc.update("insert into llm.evaluation_profile_snapshots "
        + "(id, course_id, profile_hash, profile_version, profile_content) "
        + "values (?, ?, ?, '1', '{}'::jsonb)", snapshot, course, "a".repeat(64));
    insertValid(jdbc, invocation, course, snapshot);
    assertThatThrownBy(() -> insertValid(jdbc, invocation, course, snapshot))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> jdbc.update("update llm.model_invocation_evidence "
        + "set profile_hash = 'invalid' where invocation_id = ?", invocation))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> jdbc.update("insert into llm.model_invocation_evidence "
        + "(invocation_id, course_id, evaluation_profile_snapshot_id, profile_hash, "
        + "schema_version, deployment_id, request_hash, response_hash, validation_status, "
        + "occurred_at, request_id) values (?, ?, ?, ?, '1.0', 'deployment', ?, ?, "
        + "'VALIDATED', now(), 'request')", UUID.randomUUID(), course, UUID.randomUUID(),
        "a".repeat(64), "b".repeat(64), "c".repeat(64)))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void migrationCanRunFromAnEmptyDatabase() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      var flyway = org.flywaydb.core.Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm").defaultSchema("llm").load();
      flyway.migrate();
      assertThat(flyway.info().applied()).anyMatch(migration ->
          migration.getVersion() != null && "113".equals(migration.getVersion().getVersion()));
    }
  }

  private boolean tableExists(String table) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists (select 1 from information_schema.tables "
            + "where table_schema='llm' and table_name=?)", Boolean.class, table));
  }

  private boolean indexExists(String index) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists (select 1 from pg_indexes where schemaname='llm' and indexname=?)",
        Boolean.class, index));
  }

  private static void insertValid(JdbcTemplate jdbc, UUID invocation, UUID course, UUID snapshot) {
    jdbc.update("insert into llm.model_invocation_evidence "
        + "(invocation_id, course_id, evaluation_id, evaluation_profile_snapshot_id, "
        + "profile_hash, schema_version, deployment_id, request_hash, response_hash, "
        + "validation_status, occurred_at, request_id) "
        + "values (?, ?, ?, ?, ?, '1.0', 'deployment', ?, ?, 'VALIDATED', now(), 'request')",
        invocation, course, UUID.randomUUID(), snapshot, "a".repeat(64), "b".repeat(64),
        "c".repeat(64));
  }
}
