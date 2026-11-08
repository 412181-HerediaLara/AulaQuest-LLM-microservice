package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Verifies the V100 backfill maps legacy V97 rows to immutable skill identities. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V45MigrationIT extends AbstractIntegrationIT {
  @Test
  void backfillsFavoritesAndAttachmentsToExactSkillVersion() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      Flyway flyway = flyway(postgres, "97");
      flyway.migrate();
      DataSource dataSource = dataSource(postgres);
      var legacy = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
      UUID userId = UUID.randomUUID();
      UUID courseId = UUID.randomUUID();
      legacy.update(
          "insert into llm.course_evaluator_skills (course_id, skill_key, is_active)"
              + " values (?, 'code_quality', true)", courseId);
      flyway(postgres, "99").migrate();
      legacy.update(
          "insert into llm.evaluator_skill_favorites (user_id, skill_key, version)"
              + " values (?, 'code_quality', 1)", userId);

      flyway(postgres).migrate();
      assertThat(legacy.queryForObject(
          "select count(*) from llm.evaluator_skill_artifacts where skill_key = 'code_quality'",
          Integer.class)).isEqualTo(1);
      UUID versionId = legacy.queryForObject(
          "select v.skill_version_id from llm.evaluator_skill_versions v"
              + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
              + " where a.skill_key = 'code_quality' and v.version_number = 1",
          UUID.class);
      assertThat(legacy.queryForObject(
          "select count(*) from llm.evaluator_skill_version_favorites"
              + " where user_id = ? and skill_version_id = ? and migrated_from_v44",
          Integer.class,
          userId,
          versionId)).isEqualTo(1);
      assertThat(legacy.queryForObject(
          "select count(*) from llm.evaluator_skill_attachments"
              + " where course_id = ? and skill_version_id = ? and is_active",
          Integer.class,
          courseId,
          versionId)).isEqualTo(1);
      assertThat(legacy.queryForObject(
          "select count(*) from information_schema.columns"
              + " where table_schema = 'llm' and table_name = 'evaluator_skill_usage_history'"
              + " and column_name = 'course_cohort_id'",
          Integer.class)).isZero();
      assertThat(legacy.queryForObject(
          "select count(*) from pg_indexes where schemaname = 'llm'"
              + " and indexname = 'evaluator_skill_usage_course_time_idx'",
          Integer.class)).isEqualTo(1);
    }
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
        .defaultSchema("llm")
        .createSchemas(true);
    if (target != null) {
      configuration.target(target);
    }
    return configuration
        .load();
  }

  private static DataSource dataSource(PostgreSQLContainer<?> postgres) {
    var dataSource = new DriverManagerDataSource();
    dataSource.setUrl(postgres.getJdbcUrl());
    dataSource.setUsername(postgres.getUsername());
    dataSource.setPassword(postgres.getPassword());
    return dataSource;
  }
}
