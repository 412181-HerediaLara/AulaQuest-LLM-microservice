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

/** V317 (V315 antes de la cuarta integración) retira el mecanismo viejo de overlays de desafío: aborta si hay datos y, si no, deja solo la vía por
 * borrador. Probada desde una base real en V316. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V315MigrationIT {
  private static final String RETIRED_TABLES = "('challenge_calibration_overlays',"
      + " 'challenge_calibration_overlay_skills', 'calibration_rebase_conflicts', 'calibration_cascade_tasks',"
      + " 'golden_set_derivations')";

  @Test
  void abortsWhileAnyRetiredTableOrOrphanRunHoldsDataAndThenRetiresTheMechanism() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      flyway(postgres, "316").migrate();
      JdbcTemplate jdbc = jdbc(postgres);
      Seed seed = Seed.create(jdbc);

      // 1. Un overlay con su corrida propia (el mecanismo viejo en uso).
      UUID overlay = UUID.randomUUID();
      jdbc.update("insert into llm.challenge_calibration_overlays(overlay_id,course_id,challenge_id,baseline_id,"
          + "golden_set_version_id,created_by_user_id,updated_by_user_id) values(?,?,?,?,?,?,?)",
          overlay, seed.course, seed.challenge, seed.baseline, seed.golden, seed.actor, seed.actor);
      jdbc.update("insert into llm.challenge_subcalibration_runs(course_id,challenge_id,overlay_id,"
          + "calibration_run_id,created_by_user_id) values(?,?,?,?,?)",
          seed.course, seed.challenge, overlay, seed.run, seed.actor);
      assertAborts(postgres, "llm.challenge_calibration_overlays tiene 1 fila");
      jdbc.update("delete from llm.challenge_subcalibration_runs");
      jdbc.update("delete from llm.challenge_calibration_overlays");

      // 2. Una tarea de cascada suelta.
      jdbc.update("insert into llm.calibration_cascade_tasks(course_id,challenge_id,source_run_id,idempotency_key)"
          + " values(?,?,?,?)", seed.course, seed.challenge, seed.run, UUID.randomUUID());
      assertAborts(postgres, "llm.calibration_cascade_tasks tiene 1 fila");
      jdbc.update("delete from llm.calibration_cascade_tasks");

      // 3. Una corrida propia sin borrador (solo posible si se quita el CHECK de V316).
      jdbc.update("alter table llm.challenge_subcalibration_runs drop constraint challenge_subcalibration_runs_origin_chk");
      jdbc.update("insert into llm.challenge_subcalibration_runs(course_id,challenge_id,calibration_run_id,"
          + "created_by_user_id) values(?,?,?,?)", seed.course, seed.challenge, seed.run, seed.actor);
      assertAborts(postgres, "llm.challenge_subcalibration_runs tiene 1 corrida(s) propia(s) sin draft_id");
      jdbc.update("delete from llm.challenge_subcalibration_runs");
      jdbc.update("alter table llm.challenge_subcalibration_runs add constraint challenge_subcalibration_runs_origin_chk"
          + " check (overlay_id is not null or draft_id is not null)");

      // 4. Una corrida propia por borrador (la vía vigente) sobrevive a la migración.
      UUID draft = UUID.randomUUID();
      jdbc.update("insert into llm.calibration_drafts(draft_id,course_id,challenge_id,target_type,created_by_user_id)"
          + " values(?,?,?,'CHALLENGE',?)", draft, seed.course, seed.challenge, seed.actor);
      jdbc.update("insert into llm.challenge_subcalibration_runs(course_id,challenge_id,draft_id,calibration_run_id,"
          + "state,active_slot,created_by_user_id) values(?,?,?,?,'PASSED',true,?)",
          seed.course, seed.challenge, draft, seed.run, seed.actor);

      flyway(postgres, null).migrate();

      assertThat(jdbc.queryForList("select table_name from information_schema.tables where table_schema='llm'"
          + " and table_name in " + RETIRED_TABLES, String.class)).isEmpty();
      assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema='llm'"
          + " and table_name='challenge_subcalibration_runs' and column_name='overlay_id'", String.class)).isEmpty();
      assertThat(jdbc.queryForObject("select is_nullable from information_schema.columns where table_schema='llm'"
          + " and table_name='challenge_subcalibration_runs' and column_name='draft_id'", String.class))
          .isEqualTo("NO");
      assertThat(jdbc.queryForObject("select draft_id from llm.challenge_subcalibration_runs where challenge_id=?",
          UUID.class, seed.challenge)).isEqualTo(draft);
      assertThat(jdbc.queryForObject("select active_slot from llm.challenge_subcalibration_runs where challenge_id=?",
          Boolean.class, seed.challenge)).isTrue();
      assertThatThrownBy(() -> jdbc.update("insert into llm.challenge_subcalibration_runs(course_id,challenge_id,"
          + "calibration_run_id,created_by_user_id) values(?,?,?,?)", seed.course, UUID.randomUUID(), seed.run,
          seed.actor)).hasMessageContaining("draft_id");
      assertThat(jdbc.queryForObject("select count(*) from pg_indexes where schemaname='llm'"
          + " and indexname='challenge_subcalibration_runs_draft_idx'", Integer.class)).isEqualTo(1);
      assertThat(jdbc.queryForObject("select count(*) from pg_indexes where schemaname='llm'"
          + " and indexname='challenge_subcalibration_one_active_uq'", Integer.class))
          .as("la unicidad de una corrida activa por desafío se conserva").isEqualTo(1);
      assertThat(flyway(postgres, null).info().current().getVersion().getVersion()).isEqualTo("327");
    }
  }

  private static void assertAborts(PostgreSQLContainer<?> postgres, String detail) {
    assertThatThrownBy(() -> flyway(postgres, null).migrate())
        .hasStackTraceContaining("V300 abortada")
        .hasStackTraceContaining(detail);
    JdbcTemplate jdbc = jdbc(postgres);
    assertThat(flyway(postgres, null).info().current().getVersion().getVersion())
        .as("la migración fallida no deja nada aplicado").isEqualTo("316");
    assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema='llm'"
        + " and table_name='challenge_calibration_overlays'", Integer.class)).isEqualTo(1);
  }

  /** Corrida, borrador base y baseline mínimos para sembrar filas del mecanismo viejo. */
  private record Seed(UUID course, UUID challenge, UUID actor, UUID golden, UUID baseline, UUID run) {
    static Seed create(JdbcTemplate jdbc) {
      UUID course = UUID.randomUUID(), challenge = UUID.randomUUID(), actor = UUID.randomUUID();
      UUID rubricFamily = UUID.randomUUID(), rubric = UUID.randomUUID();
      UUID goldenFamily = UUID.randomUUID(), golden = UUID.randomUUID();
      UUID adapter = UUID.randomUUID(), deployment = UUID.randomUUID();
      UUID run = UUID.randomUUID(), baseline = UUID.randomUUID();
      jdbc.update("insert into llm.course_organizations(course_id,organization_id)"
          + " values(?,'a0000000-0000-4000-8000-000000000001')", course);
      jdbc.update("insert into llm.rubric_families(id,scope,course_id,name,created_by_user_id,organization_id)"
          + " values(?,'COURSE',?,?,?,'a0000000-0000-4000-8000-000000000001')", rubricFamily, course, "test", actor);
      jdbc.update("insert into llm.rubric_version_v2(id,family_id,version_no,name,state,created_by_user_id,"
          + "published_at) values(?,?,1,?, 'PUBLISHED',?,now())", rubric, rubricFamily, "test", actor);
      jdbc.update("insert into llm.golden_set_families(id,scope,course_id,name,created_by_user_id,organization_id)"
          + " values(?,'COURSE',?,?,?,'a0000000-0000-4000-8000-000000000001')", goldenFamily, course, "test", actor);
      jdbc.update("insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,"
          + "published_at) values(?,?,1,'PUBLISHED',?,now())", golden, goldenFamily, actor);
      jdbc.update("insert into llm.model_adapters(id,provider,created_by_user_id) values(?,?,?)",
          adapter, "test", actor);
      jdbc.update("insert into llm.model_deployments(id,adapter_id,provider_key,model_id,model_version)"
          + " values(?,?,?,?,?)", deployment, adapter, "test", "model", "1");
      jdbc.update("insert into llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
          + "model_deployment_id,reason,created_by_user_id) values(?,?,?,?,?,'MANUAL',?)",
          run, course, rubric, golden, deployment, actor);
      jdbc.update("insert into llm.calibration_course_baselines(baseline_id,course_id,calibration_run_id,"
          + "rubric_version_id,golden_set_version_id,snapshot,created_by_user_id) values(?,?,?,?,?,'{}'::jsonb,?)",
          baseline, course, run, rubric, golden, actor);
      return new Seed(course, challenge, actor, golden, baseline, run);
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
