package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Verifies V103 incrementally, including its database-enforced hierarchy invariants. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V103MigrationIT extends AbstractIntegrationIT {
  @Test
  void migratesFromCurrentV102BaselineAndEnforcesHierarchyConstraintsIdempotently() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      Flyway before = flyway(postgres, "102");
      before.migrate();
      JdbcTemplate jdbc = jdbc(postgres);
      UUID course = UUID.randomUUID();
      UUID actor = UUID.randomUUID();
      UUID rubricFamily = UUID.randomUUID();
      UUID rubric = UUID.randomUUID();
      UUID goldenFamily = UUID.randomUUID();
      UUID golden = UUID.randomUUID();
      UUID goldenCase = UUID.randomUUID();
      UUID adapter = UUID.randomUUID();
      UUID deployment = UUID.randomUUID();
      jdbc.update("insert into llm.rubric_families(id,scope,course_id,name,created_by_user_id) values(?,?,?,?,?)", rubricFamily, "COURSE", course, "test", actor);
      jdbc.update("insert into llm.rubric_version_v2(id,family_id,version_no,name,state,created_by_user_id,published_at) values(?,?,?,?, 'PUBLISHED',?,now())", rubric, rubricFamily, 1, "test", actor);
      jdbc.update("insert into llm.golden_set_families(id,scope,course_id,name,created_by_user_id) values(?,?,?,?,?)", goldenFamily, "COURSE", course, "test", actor);
      jdbc.update("insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,published_at) values(?,?,?,'PUBLISHED',?,now())", golden, goldenFamily, 1, actor);
      jdbc.update("insert into llm.golden_set_cases(id,golden_set_version_id,case_order,transcript,challenge_context,author,reference_scores) values(?,?,0,?::jsonb,?::jsonb,?,?::jsonb)", goldenCase, golden, "[{\"role\":\"user\",\"content\":\"case\"}]", "{}", "test", "{\"autonomy\":50,\"clarity\":50,\"compliance\":50,\"efficiency\":50,\"progression\":50}");
      jdbc.update("insert into llm.model_adapters(id,provider,created_by_user_id) values(?,?,?)", adapter, "test", actor);
      jdbc.update("insert into llm.model_deployments(id,adapter_id,provider_key,model_id,model_version) values(?,?,?,?,?)", deployment, adapter, "test", "model", "1");
      UUID run = UUID.randomUUID();
      jdbc.update("insert into llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,model_deployment_id,reason,created_by_user_id) values(?,?,?,?,?,'MANUAL',?)", run, course, rubric, golden, deployment, actor);
      UUID challenge = UUID.randomUUID();
      jdbc.update("insert into llm.challenge_calibration_assignments(challenge_id,course_id,calibration_run_id) values(?,?,?)", challenge, course, run);

      flyway(postgres, "316").migrate();
      assertThat(jdbc.queryForObject("select revision from llm.challenge_calibration_assignments where challenge_id=?", Long.class, challenge)).isEqualTo(1L);
      assertThat(jdbc.queryForObject("select effective_scope from llm.calibration_runs where id=?", String.class, run)).isEqualTo("COURSE");

      jdbc.update("insert into llm.course_organizations(course_id,organization_id)"
          + " values(?,'a0000000-0000-4000-8000-000000000001') on conflict do nothing", course);
      UUID baseline = UUID.randomUUID();
      jdbc.update("insert into llm.calibration_course_baselines(baseline_id,course_id,calibration_run_id,rubric_version_id,golden_set_version_id,snapshot,created_by_user_id) values(?,?,?,?,?,'{}'::jsonb,?)", baseline, course, run, rubric, golden, actor);
      UUID overlay = UUID.randomUUID();
      jdbc.update("insert into llm.challenge_calibration_overlays(overlay_id,course_id,challenge_id,baseline_id,golden_set_version_id,created_by_user_id,updated_by_user_id) values(?,?,?,?,?,?,?)", overlay, course, challenge, baseline, golden, actor, actor);
      UUID subrun = UUID.randomUUID();
      jdbc.update("insert into llm.challenge_subcalibration_runs(subrun_id,course_id,challenge_id,overlay_id,calibration_run_id,active_slot,created_by_user_id) values(?,?,?,?,?,true,?)", subrun, course, challenge, overlay, run, actor);
      assertConstraintRejects(jdbc, "insert into llm.challenge_subcalibration_runs(subrun_id,course_id,challenge_id,overlay_id,calibration_run_id,active_slot,created_by_user_id) values(?,?,?,?,?,true,?)", UUID.randomUUID(), course, challenge, overlay, run, actor);

      UUID skill = jdbc.queryForObject("select skill_version_id from llm.evaluator_skill_versions limit 1", UUID.class);
      assertConstraintRejects(jdbc, "insert into llm.challenge_calibration_overlay_skills(overlay_id,skill_version_id,action,execution_order) values(?,?,?,?)", overlay, skill, "REPLACE", 0);
      jdbc.update("insert into llm.challenge_calibration_overlay_skills(overlay_id,skill_version_id,action,execution_order) values(?,?,?,?)", overlay, skill, "KEEP", 0);
      assertConstraintRejects(jdbc, "insert into llm.challenge_calibration_overlay_skills(overlay_id,skill_version_id,action,execution_order) values(?,?,?,?)", overlay, UUID.randomUUID(), "ADD", 0);

      UUID subcriterion = UUID.randomUUID();
      jdbc.update("insert into llm.rubric_subcriteria(subcriterion_id,rubric_version_id,dimension_key,subcriterion_key,label,description,weight,origin) values(?,?,?,?,?,?,0,'CHALLENGE')", subcriterion, rubric, "dimension", "zero", "Zero", "Allowed");
      assertConstraintRejects(jdbc, "insert into llm.rubric_subcriteria(subcriterion_id,rubric_version_id,dimension_key,subcriterion_key,label,description,weight,origin) values(?,?,?,?,?,?,?, 'CHALLENGE')", UUID.randomUUID(), rubric, "dimension", "negative", "Negative", "Rejected", -1);
      jdbc.update("insert into llm.calibration_subcriterion_metrics(calibration_run_id,golden_set_case_id,subcriterion_id,human_score,model_score,absolute_error,threshold) values(?,?,?,50,50,0,0)", run, goldenCase, subcriterion);
      assertConstraintRejects(jdbc, "insert into llm.calibration_subcriterion_metrics(calibration_run_id,golden_set_case_id,subcriterion_id,human_score,model_score,absolute_error,threshold) values(?,?,?,101,50,0,0)", UUID.randomUUID(), goldenCase, subcriterion);
      assertConstraintRejects(jdbc, "insert into llm.calibration_subcriterion_metrics(calibration_run_id,golden_set_case_id,subcriterion_id,human_score,model_score,absolute_error,threshold) values(?,?,?,50,-1,0,0)", UUID.randomUUID(), goldenCase, subcriterion);
      assertConstraintRejects(jdbc, "insert into llm.calibration_subcriterion_metrics(calibration_run_id,golden_set_case_id,subcriterion_id,human_score,model_score,absolute_error,threshold) values(?,?,?,50,50,-1,0)", UUID.randomUUID(), goldenCase, subcriterion);
      assertConstraintRejects(jdbc, "insert into llm.calibration_subcriterion_metrics(calibration_run_id,golden_set_case_id,subcriterion_id,human_score,model_score,absolute_error,threshold) values(?,?,?,50,50,0,-1)", UUID.randomUUID(), goldenCase, subcriterion);
      UUID policy = UUID.randomUUID();
      jdbc.update("insert into llm.calibration_policies(policy_id,updated_by_user_id) values(?,?)", policy, actor);
      assertConstraintRejects(jdbc, "insert into llm.calibration_policies(policy_id,updated_by_user_id) values(?,?)", UUID.randomUUID(), actor);

      // V317 retira los overlays y aborta si quedan filas: este IT prueba V103, así que migra hasta V316.
      flyway(postgres, "316").migrate();
      assertThat(jdbc.queryForObject("select count(*) from llm.challenge_subcalibration_runs where subrun_id=?", Integer.class, subrun)).isEqualTo(1);
    }
  }

  private static void assertConstraintRejects(JdbcTemplate jdbc, String sql, Object... args) {
    assertThatThrownBy(() -> jdbc.update(sql, args)).isInstanceOfAny(SQLException.class, org.springframework.dao.DataIntegrityViolationException.class);
  }

  private static PostgreSQLContainer<?> newContainer() {
    return new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres) {
    return flyway(postgres, null);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).schemas("llm").defaultSchema("llm");
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    return new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
  }
}
