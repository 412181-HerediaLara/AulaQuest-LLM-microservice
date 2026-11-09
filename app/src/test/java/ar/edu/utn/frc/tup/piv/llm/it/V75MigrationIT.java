package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Verifica V109 de forma incremental contra el esquema previo y filas legacy. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V75MigrationIT {

  @Test
  void addsCloneAuditCohortColumnAndIndexIncrementallyAndIdempotently() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      flyway(postgres, "108").migrate();
      JdbcTemplate jdbc = jdbc(postgres);
      UUID origin = versionId(jdbc, 0);
      UUID clone = versionId(jdbc, 1);
      UUID legacyIncident = UUID.randomUUID();
      jdbc.update("insert into llm.evaluator_skill_clone_audits"
          + " (origin_skill_version_id,clone_skill_version_id,origin_incident_id,flagged)"
          + " values (?,?,?,true)", origin, clone, legacyIncident);

      flyway(postgres).migrate();

      assertThat(jdbc.queryForObject("select count(*) from information_schema.columns"
          + " where table_schema='llm' and table_name='evaluator_skill_clone_audits'"
          + " and column_name='course_cohort_id'", Integer.class)).isEqualTo(1);
      assertThat(jdbc.queryForObject("select course_cohort_id from llm.evaluator_skill_clone_audits"
          + " where origin_incident_id=?", UUID.class, legacyIncident)).isNull();

      UUID cohort = UUID.randomUUID();
      UUID newIncident = UUID.randomUUID();
      jdbc.update("insert into llm.evaluator_skill_clone_audits"
          + " (origin_skill_version_id,clone_skill_version_id,origin_incident_id,course_cohort_id)"
          + " values (?,?,?,?)", origin, clone, newIncident, cohort);
      assertThat(jdbc.queryForObject("select course_cohort_id from llm.evaluator_skill_clone_audits"
          + " where origin_incident_id=?", UUID.class, newIncident)).isEqualTo(cohort);
      assertThat(jdbc.queryForObject("select count(*) from pg_indexes where schemaname='llm'"
          + " and indexname='evaluator_skill_clone_audits_cohort_idx'", Integer.class)).isEqualTo(1);

      flyway(postgres).migrate();
      assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_skill_clone_audits",
          Integer.class)).isEqualTo(2);
    }
  }

  private static UUID versionId(JdbcTemplate jdbc, int offset) {
    return jdbc.queryForList("select skill_version_id from llm.evaluator_skill_versions"
        + " order by skill_version_id", UUID.class).get(offset);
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
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
        postgres.getPassword()).schemas("llm").defaultSchema("llm");
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    DataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
        postgres.getPassword());
    return new JdbcTemplate(dataSource);
  }
}
