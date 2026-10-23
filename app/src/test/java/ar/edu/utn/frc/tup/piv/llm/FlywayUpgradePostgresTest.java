package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Upgrades real PostgreSQL databases from V169 and a populated V177 to head. The head is not
 * pinned: a later migration must not break these upgrades, so the tests check that nothing stays
 * pending and that at least V180 (the authoring and agent migrations they cover) was applied. */
class FlywayUpgradePostgresTest {

  /** Last migration these upgrades were written for; head may be newer. */
  private static final MigrationVersion COVERED = MigrationVersion.fromVersion("180");

  /** Migrations from V178 to {@link #COVERED}: the minimum a V177 database has to run. */
  private static final int COVERED_AFTER_V177 = 3;

  @Test
  void v178UpgradesAV169DatabaseWithAuthoringTablesAndConstraints() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16")
            .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "169").migrate();

      try (Connection connection = connection(postgres);
          Statement statement = connection.createStatement()) {
        assertThat(count(statement,
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name in ('authoring_requests', 'authoring_changesets')"))
            .isZero();
      }

      Flyway head = flyway(postgres, null);
      head.migrate();
      assertThat(head.info().pending()).isEmpty();
      assertThat(head.info().current().getVersion()).isGreaterThanOrEqualTo(COVERED);

      try (Connection connection = connection(postgres);
          Statement statement = connection.createStatement()) {
        assertThat(count(statement,
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name in ('authoring_requests', 'authoring_changesets')"))
            .isEqualTo(2);
        assertThat(constraint(statement, "function_model_config_function_check"))
            .contains("authoring");
        assertThat(constraint(statement, "course_function_model_config_function_check"))
            .contains("authoring");
        assertThat(constraint(statement, "ai_call_log_domain_check")).contains("authoring");
      }
    }
  }

  @Test
  void v178UpgradesAPopulatedV177DatabaseWithoutLosingPracticalRows() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16")
            .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "177").migrate();
      JdbcTemplate jdbc = jdbc(postgres);
      UUID cohort = UUID.randomUUID();
      UUID legacy = UUID.randomUUID();
      UUID deployment = seedPracticalGraderDeployment(jdbc, cohort, UUID.randomUUID());
      insertCallLog(postgres, legacy, "practical_grader");

      List<Map<String, Object>> history = jdbc.queryForList(
          "select installed_rank, version, description, script, checksum, success"
              + " from llm.flyway_schema_history order by installed_rank");
      List<Map<String, Object>> globalFunctions = practicalGraderGlobalFunctions(jdbc);
      List<Map<String, Object>> courseFunctions = practicalGraderCourseFunctions(jdbc, cohort);
      List<Map<String, Object>> callLogs = callLogs(jdbc, legacy);
      assertThat(globalFunctions).hasSize(1);
      assertThat(courseFunctions).hasSize(1);
      assertThat(callLogs).hasSize(1);

      try (Connection connection = connection(postgres);
          Statement statement = connection.createStatement()) {
        assertThat(count(statement,
            "select count(*) from llm.flyway_schema_history where version = '177' and success"))
            .isEqualTo(1);
        assertThat(count(statement,
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name = 'authoring_requests'"))
            .isZero();
      }

      Flyway head = flyway(postgres, null);
      int pending = head.info().pending().length;
      assertThat(pending).isGreaterThanOrEqualTo(COVERED_AFTER_V177);
      assertThat(head.migrate().migrationsExecuted).isEqualTo(pending);
      head.validate();
      assertThat(head.info().pending()).isEmpty();
      MigrationVersion current = head.info().current().getVersion();
      assertThat(current).isGreaterThanOrEqualTo(COVERED);

      List<Map<String, Object>> migratedHistory = jdbc.queryForList(
          "select installed_rank, version, description, script, checksum, success"
              + " from llm.flyway_schema_history order by installed_rank");
      assertThat(migratedHistory).hasSize(history.size() + pending);
      assertThat(migratedHistory.subList(0, history.size())).isEqualTo(history);
      assertThat(migratedHistory.get(migratedHistory.size() - 1))
          .containsEntry("version", current.toString())
          .containsEntry("success", true);
      assertThat(practicalGraderGlobalFunctions(jdbc)).isEqualTo(globalFunctions);
      assertThat(practicalGraderCourseFunctions(jdbc, cohort)).isEqualTo(courseFunctions);
      assertThat(callLogs(jdbc, legacy)).isEqualTo(callLogs);

      try (Connection connection = connection(postgres);
          Statement statement = connection.createStatement()) {
        assertThat(constraint(statement, "function_model_config_function_check"))
            .contains("practical_grader", "authoring", "open_answer_grader");
        assertThat(constraint(statement, "course_function_model_config_function_check"))
            .contains("practical_grader", "authoring", "open_answer_grader");
        assertThat(constraint(statement, "ai_call_log_domain_check"))
            .contains("practical_grader", "authoring");
      }

      jdbc.update(
          "insert into llm.function_model_config (function, model_deployment_id, enabled,"
              + " updated_at) values ('authoring', ?, true, now())",
          deployment);
      jdbc.update(
          "insert into llm.course_function_model_config"
              + " (course_cohort_id, function, model_deployment_id)"
              + " values (?, 'authoring', ?)",
          cohort,
          deployment);
      insertCallLog(postgres, UUID.randomUUID(), "authoring");
    }
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    return new JdbcTemplate(new DriverManagerDataSource(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
  }

  private static UUID seedPracticalGraderDeployment(
      JdbcTemplate jdbc, UUID cohort, UUID teacher) {
    UUID credential = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    jdbc.update(
        "insert into llm.provider_credentials (id, provider_key, display_name,"
            + " public_configuration, encrypted_secrets, secret_nonce, secret_mask,"
            + " created_by_user_id, state) values (?, 'fake', 'fake', '{}'::jsonb, ?, ?,"
            + " 'fake', ?, 'ACTIVE')",
        credential,
        new byte[] {0},
        new byte[] {0},
        teacher);
    jdbc.update(
        "insert into llm.model_deployments (id, credential_id, provider_key, adapter_version,"
            + " model_id, model_version, capabilities, evaluator_state) values (?, ?, 'fake',"
            + " '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE')",
        deployment,
        credential,
        "practical-grader-" + deployment);
    jdbc.update(
        "insert into llm.function_model_config (function, model_deployment_id, enabled,"
            + " updated_at) values ('practical_grader', ?, true, now())",
        deployment);
    jdbc.update(
        "insert into llm.course_function_model_config"
            + " (course_cohort_id, function, model_deployment_id)"
            + " values (?, 'practical_grader', ?)",
        cohort,
        deployment);
    return deployment;
  }

  private static List<Map<String, Object>> practicalGraderGlobalFunctions(JdbcTemplate jdbc) {
    return jdbc.queryForList(
        "select function, model_deployment_id, enabled, updated_at"
            + " from llm.function_model_config where function = 'practical_grader'");
  }

  private static List<Map<String, Object>> practicalGraderCourseFunctions(
      JdbcTemplate jdbc, UUID cohort) {
    return jdbc.queryForList(
        "select course_cohort_id, function, model_deployment_id, enabled, activation_state"
            + " from llm.course_function_model_config where course_cohort_id = ?",
        cohort);
  }

  private static List<Map<String, Object>> callLogs(JdbcTemplate jdbc, UUID id) {
    return jdbc.queryForList(
        "select id, function_key, provider, model, domain, input_tokens, output_tokens,"
            + " cost_usd, latency_ms, outcome, attempts from llm.ai_call_log where id = ?",
        id);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true);
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static Connection connection(PostgreSQLContainer<?> postgres) throws Exception {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

  private static int count(Statement statement, String sql) throws Exception {
    try (ResultSet result = statement.executeQuery(sql)) {
      result.next();
      return result.getInt(1);
    }
  }

  private static String constraint(Statement statement, String name) throws Exception {
    try (ResultSet result = statement.executeQuery(
        "select pg_get_constraintdef(c.oid) from pg_constraint c"
            + " join pg_class t on t.oid = c.conrelid"
            + " join pg_namespace n on n.oid = t.relnamespace"
            + " where n.nspname = 'llm' and c.conname = '" + name + "'")) {
      result.next();
      return result.getString(1);
    }
  }

  private static void insertCallLog(
      PostgreSQLContainer<?> postgres, UUID id, String domain) throws Exception {
    try (Connection connection = connection(postgres);
        PreparedStatement insert = connection.prepareStatement(
            "insert into llm.ai_call_log(id,occurred_at,function_key,provider,model,domain,"
                + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
                + " values (?,clock_timestamp(),'SYNTHETIC','synthetic','model',?,1,2,0,0,'OK',1)")) {
      insert.setObject(1, id);
      insert.setString(2, domain);
      insert.executeUpdate();
    }
  }
}
