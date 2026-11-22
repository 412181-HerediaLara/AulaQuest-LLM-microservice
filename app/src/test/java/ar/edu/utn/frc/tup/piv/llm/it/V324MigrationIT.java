package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** V326 (V324 antes de la cuarta integración) retira las tablas y columnas muertas: aborta si alguna tiene datos y, si no, las quita sin tocar las que
 * todavía tienen lector. Probada desde una base real en V325. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V324MigrationIT {
  private static final String ORGANIZATION = "a0000000-0000-4000-8000-000000000001";
  private static final String RETIRED_TABLES = "('verification_policies', 'rubric_subcriteria',"
      + " 'golden_set_case_subcriterion_references', 'resolved_verification_candidates', 'pending_evaluations')";

  @Test
  void abortsWhileAnyRetiredTableOrColumnHoldsDataAndThenRetiresThemKeepingTheTablesThatAreStillRead() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      flyway(postgres, "325").migrate();
      JdbcTemplate jdbc = jdbc(postgres);
      UUID actor = UUID.randomUUID();
      UUID course = UUID.randomUUID();
      jdbc.update("insert into llm.course_organizations(course_id,organization_id) values(?,?::uuid)",
          course, ORGANIZATION);

      // 1. Una política de verificación.
      jdbc.update("insert into llm.verification_policies(organization_id,course_cohort_id,interval_seconds,"
          + "updated_by_user_id) values(?::uuid,?,3600,?)", ORGANIZATION, course, actor);
      assertAborts(postgres, "llm.verification_policies tiene 1 fila");
      jdbc.update("delete from llm.verification_policies");

      // 2. Un subcriterio de rúbrica, con una métrica que lo referencia (la tabla de métricas se conserva).
      Seed seed = Seed.create(jdbc);
      UUID subcriterion = UUID.randomUUID();
      jdbc.update("insert into llm.rubric_subcriteria(subcriterion_id,rubric_version_id,dimension_key,"
          + "subcriterion_key,label,description,weight,origin) values(?,?,'CLARITY','detail','Detail','Detail',50,'COURSE')",
          subcriterion, seed.rubric);
      assertAborts(postgres, "llm.rubric_subcriteria tiene 1 fila");
      jdbc.update("delete from llm.rubric_subcriteria");

      // 2b. Una fila de la cola vieja de evaluaciones pendientes (sin FK, como quedó en una base real).
      jdbc.execute("set session_replication_role = replica;"
          + " insert into llm.pending_evaluations(attempt_id, assignment_challenge_id, calibration_run_id,"
          + " idempotency_key) values ('" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', '"
          + UUID.randomUUID() + "', '" + UUID.randomUUID() + "')");
      assertAborts(postgres, "llm.pending_evaluations tiene 1 fila");
      jdbc.execute("delete from llm.pending_evaluations");

      // 3. Un valor en expiration_days de cada tabla de perfiles.
      jdbc.update("insert into llm.course_calibration_profiles(course_id,expiration_days,configured_by_user_id)"
          + " values(?,30,?)", course, actor);
      assertAborts(postgres, "llm.course_calibration_profiles.expiration_days tiene 1 valor(es)");
      jdbc.update("update llm.course_calibration_profiles set expiration_days = null");
      jdbc.update("insert into llm.institutional_calibration_profiles(organization_id,golden_set_version_id,"
          + "rubric_version_id,configured_by_user_id,expiration_days) values(?::uuid,?,?,?,45)",
          ORGANIZATION, seed.golden, seed.rubric, actor);
      assertAborts(postgres, "llm.institutional_calibration_profiles.expiration_days tiene 1 valor(es)");
      jdbc.update("update llm.institutional_calibration_profiles set expiration_days = null");

      // 4. Sin datos en lo que se retira, la migración corre y deja lo que todavía tiene lector.
      flyway(postgres, null).migrate();

      assertThat(jdbc.queryForList("select table_name from information_schema.tables where table_schema='llm'"
          + " and table_name in " + RETIRED_TABLES, String.class)).isEmpty();
      assertThat(jdbc.queryForList("select table_name from information_schema.columns where table_schema='llm'"
          + " and column_name='expiration_days'", String.class)).isEmpty();
      assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='llm'"
          + " and table_name in ('calibration_policies','calibration_subcriterion_metrics',"
          + "'institutional_calibration_profiles','course_calibration_profiles')", Integer.class)).isEqualTo(4);
      assertThat(jdbc.queryForList("select typname from pg_type t join pg_namespace n on n.oid = t.typnamespace"
          + " where n.nspname = 'llm' and typname = 'evaluation_state'", String.class)).isEmpty();
      assertThat(jdbc.queryForObject("select count(*) from pg_indexes where schemaname='llm'"
          + " and indexname='evaluation_doubts_evaluation_scope_uq'", Integer.class)).isZero();
      assertThat(jdbc.queryForObject("select count(*) from pg_constraint where conrelid ="
          + " 'llm.calibration_subcriterion_metrics'::regclass and contype='f'"
          + " and conname like '%subcriterion_id%'", Integer.class)).isZero();
      assertThat(flyway(postgres, null).info().current().getVersion().getVersion()).isEqualTo("327");
    }
  }

  private static void assertAborts(PostgreSQLContainer<?> postgres, String detail) {
    assertThatThrownBy(() -> flyway(postgres, null).migrate())
        .hasStackTraceContaining("V310 abortada")
        .hasStackTraceContaining(detail);
    JdbcTemplate jdbc = jdbc(postgres);
    assertThat(flyway(postgres, null).info().current().getVersion().getVersion())
        .as("la migración fallida no deja nada aplicado").isEqualTo("325");
    assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='llm'"
        + " and table_name='verification_policies'", Integer.class)).isEqualTo(1);
  }

  /** Rúbrica y golden set publicados mínimos para sembrar un subcriterio y un perfil institucional. */
  private record Seed(UUID rubric, UUID golden) {
    static Seed create(JdbcTemplate jdbc) {
      UUID actor = UUID.randomUUID();
      UUID rubricFamily = UUID.randomUUID(), rubric = UUID.randomUUID();
      UUID goldenFamily = UUID.randomUUID(), golden = UUID.randomUUID();
      jdbc.update("insert into llm.rubric_families(id,scope,name,created_by_user_id,organization_id)"
          + " values(?,'PLATFORM',?,?,?::uuid)", rubricFamily, "test", actor, ORGANIZATION);
      jdbc.update("insert into llm.rubric_version_v2(id,family_id,version_no,name,state,created_by_user_id,"
          + "published_at) values(?,?,1,?, 'PUBLISHED',?,now())", rubric, rubricFamily, "test", actor);
      jdbc.update("insert into llm.golden_set_families(id,scope,name,created_by_user_id,organization_id)"
          + " values(?,'PLATFORM',?,?,?::uuid)", goldenFamily, "test", actor, ORGANIZATION);
      jdbc.update("insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,"
          + "published_at) values(?,?,1,'PUBLISHED',?,now())", golden, goldenFamily, actor);
      return new Seed(rubric, golden);
    }
  }

  private static PostgreSQLContainer<?> newContainer() {
    return new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16")
        .asCompatibleSubstituteFor("postgres"));
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm");
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    return new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
        postgres.getPassword()));
  }
}
