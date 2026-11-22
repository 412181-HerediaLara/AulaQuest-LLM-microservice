package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Verifica V111 desde un esquema vacío y después del baseline con datos previos. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V77MigrationIT extends AbstractIntegrationIT {

  @Test
  void migratesFromAnEmptySchema() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      flyway(postgres).migrate();
      JdbcTemplate jdbc = jdbc(postgres);

      assertThat(tableExists(jdbc, "verification_policies")).as("retirada en V324").isFalse();
      assertThat(tableExists(jdbc, "calibration_verification_windows")).isTrue();
      assertThat(tableExists(jdbc, "calibration_verification_results")).isTrue();
      assertThat(tableExists(jdbc, "calibration_verification_audit")).isTrue();
      assertThat(tableExists(jdbc, "evaluator_availability_snapshots")).isTrue();
      assertUniqueConstraint(jdbc);
      assertLeaseIndexPredicate(jdbc);
    }
  }

  @Test
  void appliesAfterV76AndPreservesSeededRowsAndConstraints() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      flyway(postgres, "110").migrate();
      JdbcTemplate jdbc = jdbc(postgres);
      UUID cohortId = UUID.randomUUID();
      UUID incidentId = UUID.randomUUID();
      jdbc.update(
          "insert into llm.evaluator_incidents (id, status, reason_code, opened_at) "
              + "values (?, 'OPEN', 'PROVIDER_UNAVAILABLE', now())",
          incidentId);
      jdbc.update(
          "insert into llm.calibration_required_resources "
              + "(resource_type, external_resource_id, course_cohort_id, source_version) "
              + "values ('COURSE', ?, ?, 1)",
          UUID.randomUUID(), cohortId);

      flyway(postgres).migrate();

      assertThat(jdbc.queryForObject(
          "select count(*) from llm.evaluator_incidents where id = ?", Integer.class, incidentId))
          .isEqualTo(1);
      assertThat(jdbc.queryForObject(
          "select count(*) from llm.calibration_required_resources where course_cohort_id = ?",
          Integer.class, cohortId)).isEqualTo(1);

      UUID activationId = UUID.randomUUID();
      UUID firstId = insertWindow(jdbc, cohortId, activationId, "same-window", "SCHEDULED", null);
      assertThatThrownBy(() -> insertWindow(
          jdbc, cohortId, activationId, "same-window", "SCHEDULED", null))
          .isInstanceOf(RuntimeException.class);
      assertThat(firstId).isNotNull();

      assertThatThrownBy(() -> insertWindow(
          jdbc, cohortId, UUID.randomUUID(), "manual-without-reason", "MANUAL", "   "))
          .isInstanceOf(RuntimeException.class);

      UUID snapshotId = UUID.randomUUID();
      assertThatThrownBy(() -> jdbc.update(
          "insert into llm.evaluator_availability_snapshots "
              + "(snapshot_id, availability, reason_code, incident_id, observed_at, request_id) "
              + "values (?, 'UNAVAILABLE', 'PROVIDER_UNAVAILABLE', ?, now(), 'request-v77')",
          snapshotId, UUID.randomUUID())).isInstanceOf(RuntimeException.class);
      assertLeaseIndexPredicate(jdbc);
    }
  }

  private static UUID insertWindow(
      JdbcTemplate jdbc,
      UUID cohortId,
      UUID activationId,
      String windowKey,
      String origin,
      String reason) {
    UUID verificationId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.calibration_verification_windows "
            + "(verification_id, course_cohort_id, activation_id, window_key, origin, reason) "
            + "values (?, ?, ?, ?, ?, ?)",
        verificationId, cohortId, activationId, windowKey, origin, reason);
    return verificationId;
  }

  private static boolean tableExists(JdbcTemplate jdbc, String tableName) {
    return Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists (select 1 from information_schema.tables "
            + "where table_schema = 'llm' and table_name = ?)",
        Boolean.class,
        tableName));
  }

  private static void assertUniqueConstraint(JdbcTemplate jdbc) {
    String constraint = jdbc.queryForObject(
        "select pg_get_constraintdef(oid) from pg_constraint "
            + "where conrelid = 'llm.calibration_verification_windows'::regclass "
            + "and contype = 'u' "
            + "and pg_get_constraintdef(oid) = 'UNIQUE (activation_id, window_key)'",
        String.class);
    assertThat(constraint).isEqualTo("UNIQUE (activation_id, window_key)");
  }

  private static void assertLeaseIndexPredicate(JdbcTemplate jdbc) {
    String predicate = jdbc.queryForObject(
        "select indexdef from pg_indexes where schemaname = 'llm' "
            + "and indexname = 'calibration_verification_windows_lease_idx'",
        String.class);
    String normalizedPredicate = predicate.replace("::text", "")
        .replace("(", "")
        .replace(")", "")
        .replace(" ", "");
    assertThat(normalizedPredicate).contains("state='RUNNING'");
  }

  private static PostgreSQLContainer<?> newContainer() {
    return new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres) {
    return flyway(postgres, null);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm")
        .defaultSchema("llm");
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    DataSource dataSource = new DriverManagerDataSource(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    return new JdbcTemplate(dataSource);
  }
}
