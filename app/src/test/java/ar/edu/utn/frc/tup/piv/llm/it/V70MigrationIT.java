package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Verifies V104 incrementally against the pre-V104 schema and legacy audit rows. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V70MigrationIT extends AbstractIntegrationIT {
  @Test
  void migratesLegacyAuditRowsAndAddsReviewConstraintsIdempotently() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      flyway(postgres, "103").migrate();
      JdbcTemplate legacy = jdbc(postgres);
      UUID origin = versionId(legacy, 0);
      UUID clone = versionId(legacy, 1);
      UUID incidentTrue = UUID.randomUUID();
      UUID incidentFalse = UUID.randomUUID();
      legacy.update("insert into llm.evaluator_skill_clone_audits"
          + " (origin_skill_version_id,clone_skill_version_id,origin_incident_id,flagged)"
          + " values (?,?,?,true),(?,?,?,false)", origin, clone, incidentTrue,
          origin, clone, incidentFalse);

      flyway(postgres).migrate();
      assertThat(legacy.queryForObject("select status from llm.evaluator_skill_clone_audits"
          + " where origin_incident_id=?", String.class, incidentTrue))
          .isEqualTo("REVIEW_REQUIRED");
      assertThat(legacy.queryForObject("select status from llm.evaluator_skill_clone_audits"
          + " where origin_incident_id=?", String.class, incidentFalse))
          .isEqualTo("DISMISSED");

      assertConstraintRejects(legacy, "insert into llm.evaluator_skill_clone_audits"
          + " (origin_skill_version_id,clone_skill_version_id,status) values (?,?,?)",
          origin, clone, "INVALID");
      assertConstraintRejects(legacy, "insert into llm.evaluator_skill_clone_audits"
          + " (origin_skill_version_id,clone_skill_version_id) values (?,?)", origin, origin);

      UUID user = UUID.randomUUID();
      UUID favorite = UUID.randomUUID();
      legacy.update("insert into llm.evaluator_skill_version_favorites"
          + " (user_id,skill_version_id,favorite_id,visibility_at_favorite,availability)"
          + " values (?,?,?,?,?)", user, origin, favorite, "PUBLIC", "AVAILABLE");
      assertConstraintRejects(legacy, "update llm.evaluator_skill_version_favorites"
          + " set visibility_at_favorite='BROKEN' where favorite_id=?", favorite);
      assertConstraintRejects(legacy, "update llm.evaluator_skill_version_favorites"
          + " set availability='BROKEN' where favorite_id=?", favorite);
      legacy.update("insert into llm.evaluator_skill_favorite_visibility_history"
          + " (favorite_id,new_status,reason_code) values (?,?,?)", favorite, "AVAILABLE", "test");
      assertConstraintRejects(legacy, "delete from llm.evaluator_skill_version_favorites"
          + " where favorite_id=?", favorite);
      assertThat(legacy.queryForObject("select count(*) from pg_indexes where schemaname='llm'"
          + " and indexname='evaluator_skill_favorite_visibility_history_idx'", Integer.class))
          .isEqualTo(1);
      assertThat(legacy.queryForObject("select count(*) from information_schema.columns"
          + " where table_schema='llm' and table_name='evaluator_skill_favorite_visibility_history'"
          + " and column_name in ('favorite_id','previous_status','new_status','changed_by_user_id',"
          + "'reason_code','request_id','traceparent','changed_at')", Integer.class)).isEqualTo(8);
      assertThat(legacy.queryForObject("select delete_rule from information_schema.referential_constraints"
          + " where constraint_name=(select constraint_name from information_schema.key_column_usage"
          + " where table_schema='llm' and table_name='evaluator_skill_favorite_visibility_history'"
          + " and column_name='favorite_id' limit 1)", String.class)).isEqualTo("RESTRICT");

      flyway(postgres).migrate();
      assertThat(legacy.queryForObject("select count(*) from llm.evaluator_skill_clone_audits",
          Integer.class)).isEqualTo(2);
    }
  }

  private static UUID versionId(JdbcTemplate jdbc, int offset) {
    return jdbc.queryForList("select skill_version_id from llm.evaluator_skill_versions"
        + " order by skill_version_id", UUID.class).get(offset);
  }

  private static void assertConstraintRejects(JdbcTemplate jdbc, String sql, Object... args) {
    assertThatThrownBy(() -> jdbc.update(sql, args)).isInstanceOfAny(SQLException.class,
        org.springframework.dao.DataIntegrityViolationException.class);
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
