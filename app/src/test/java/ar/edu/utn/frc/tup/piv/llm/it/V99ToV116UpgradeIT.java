package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Covers the deployed V97-to-V116 upgrade path, including the V100 legacy backfill. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V99ToV116UpgradeIT {

  @Test
  void upgradesLegacySkillRowsThroughCurrentHead() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "97").migrate();
      JdbcTemplate jdbc = jdbc(postgres);

      UUID courseId = UUID.randomUUID();
      jdbc.update("insert into llm.course_evaluator_skills (course_id, skill_key, is_active) "
          + "values (?, 'code_quality', true)", courseId);

      flyway(postgres, "99").migrate();
      UUID userId = UUID.randomUUID();
      jdbc.update("insert into llm.evaluator_skill_favorites (user_id, skill_key, version) "
          + "values (?, 'code_quality', 1)", userId);

      Flyway head = flyway(postgres);
      head.migrate();

      UUID versionId = jdbc.queryForObject("select v.skill_version_id "
          + "from llm.evaluator_skill_versions v "
          + "join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id "
          + "where a.skill_key = 'code_quality' and v.version_number = 1", UUID.class);
      assertThat(jdbc.queryForObject("select count(*) "
          + "from llm.evaluator_skill_version_favorites "
          + "where user_id = ? and skill_version_id = ? and migrated_from_v44", Integer.class,
          userId, versionId)).isEqualTo(1);
      assertThat(jdbc.queryForObject("select count(*) "
          + "from llm.evaluator_skill_attachments "
          + "where course_id = ? and skill_version_id = ? and is_active", Integer.class,
          courseId, versionId)).isEqualTo(1);
      assertThat(head.info().applied()).anyMatch(migration -> migration.getVersion() != null
          && "116".equals(migration.getVersion().getVersion()));
    }
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres) {
    return flyway(postgres, null);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true);
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    return new JdbcTemplate(new DriverManagerDataSource(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
  }
}
