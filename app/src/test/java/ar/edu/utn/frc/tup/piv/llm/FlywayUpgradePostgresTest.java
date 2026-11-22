package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

  /** Organization the deployment declares as owner of the rows without a course (TUP in production). */
  private static final UUID EXISTING_DATA_ORGANIZATION = UUID.fromString("a0000000-0000-4000-8000-000000000001");

  /** Another organization, owner of a registered course. */
  private static final UUID OTHER_ORGANIZATION = UUID.fromString("b0000000-0000-4000-8000-000000000002");

  @Test
  void v218StopsWithTheMissingStepAndLeavesTheDatabaseAsItWas() throws Exception {
    try (PostgreSQLContainer<?> postgres = pgvector()) {
      postgres.start();
      flyway(postgres, "217").migrate();
      JdbcTemplate jdbc = jdbc(postgres);

      assertThatThrownBy(() -> flyway(postgres, null, "${EXISTING_DATA_ORGANIZATION_ID}").migrate())
          .hasMessageContaining("EXISTING_DATA_ORGANIZATION_ID no es un UUID");

      UUID global = credential(jdbc, "GLOBAL", null, null, "Groq");
      assertThatThrownBy(() -> flyway(postgres, null).migrate())
          .hasMessageContaining("falta el UPDATE del paso 6 del PR 1");

      jdbc.update("update llm.provider_credentials set organization_id = ? where id = ?",
          EXISTING_DATA_ORGANIZATION, global);
      credential(jdbc, "GLOBAL", null, EXISTING_DATA_ORGANIZATION, "groq");
      assertThatThrownBy(() -> flyway(postgres, null).migrate())
          .hasMessageContaining("mismo nombre en una organización");

      assertThat(flyway(postgres, null).info().current().getVersion())
          .isEqualTo(MigrationVersion.fromVersion("217"));
    }
  }

  @Test
  void v218AssignsEachExistingRowToItsOrganization() throws Exception {
    try (PostgreSQLContainer<?> postgres = pgvector()) {
      postgres.start();
      flyway(postgres, "217").migrate();
      JdbcTemplate jdbc = jdbc(postgres);
      UUID registered = UUID.randomUUID();
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
          registered, OTHER_ORGANIZATION);
      UUID global = credential(jdbc, "GLOBAL", null, EXISTING_DATA_ORGANIZATION, "Global");
      UUID ownCourse = credential(jdbc, "COURSE", registered, null, "Curso");
      jdbc.update("alter table llm.provider_credentials disable trigger fill_organization_id");
      UUID unregistered = credential(jdbc, "COURSE", UUID.randomUUID(), null, "Sin registrar");
      jdbc.update("alter table llm.provider_credentials enable trigger fill_organization_id");
      UUID personal = jdbc.queryForObject(
          "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
              + " secret_mask, created_by_user_id, scope, owner_user_id, state)"
              + " values ('fake', 'Mía', ?, ?, 'x', ?, 'USER', ?, 'DISABLED') returning id", UUID.class, new byte[] {0}, new byte[] {0}, UUID.randomUUID(),
          UUID.randomUUID());
      UUID deployment = UUID.randomUUID();
      jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
          + " model_version, capabilities) values (?, ?, 'fake', '1', 'm', '1', '{}'::jsonb)", deployment, global);
      jdbc.update("insert into llm.function_model_config (function, model_deployment_id) values ('tutor', ?)",
          deployment);
      jdbc.update("insert into llm.function_model_backups (function, priority, model_deployment_id)"
          + " values ('tutor', 1, ?)", deployment);
      jdbc.update("insert into llm.ai_provider_funds (provider_key, amount_usd, reason, created_by, credential_id)"
          + " values ('fake', 1, 'con key', ?, ?)", UUID.randomUUID(), ownCourse);
      jdbc.update("insert into llm.ai_provider_funds (provider_key, amount_usd, reason, created_by)"
          + " values ('fake', 1, 'sin key', ?)", UUID.randomUUID());
      jdbc.update("insert into llm.gateway_budget_policies (function_key, max_calls, max_tokens, max_cost_usd,"
          + " reason) values ('EVALUATOR', 1, 1, 1, 'seed')");
      jdbc.update("insert into llm.evaluator_incidents (id, reason_code) values (?, 'TIMEOUT')", UUID.randomUUID());

      flyway(postgres, null).migrate();

      assertThat(organizationOf(jdbc, "provider_credentials", "id", global)).isEqualTo(EXISTING_DATA_ORGANIZATION);
      assertThat(organizationOf(jdbc, "provider_credentials", "id", ownCourse)).isEqualTo(OTHER_ORGANIZATION);
      assertThat(organizationOf(jdbc, "provider_credentials", "id", unregistered))
          .isEqualTo(EXISTING_DATA_ORGANIZATION);
      assertThat(organizationOf(jdbc, "provider_credentials", "id", personal)).isNull();
      assertThat(jdbc.queryForList("select distinct organization_id from llm.function_model_config"
          + " union select organization_id from llm.function_model_backups"
          + " union select organization_id from llm.gateway_budget_policies"
          + " union select organization_id from llm.evaluator_incidents", UUID.class))
          .containsExactly(EXISTING_DATA_ORGANIZATION);
      assertThat(jdbc.queryForList("select reason || '=' || organization_id from llm.ai_provider_funds",
          String.class))
          .containsExactlyInAnyOrder("con key=" + OTHER_ORGANIZATION, "sin key=" + EXISTING_DATA_ORGANIZATION);

      jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id)"
          + " values (?, 'tutor', ?)", OTHER_ORGANIZATION, deployment);
      assertThatThrownBy(() -> credential(jdbc, "GLOBAL", null, null, "Otra"))
          .hasMessageContaining("provider_credentials_organization_chk");
    }
  }

  @Test
  void v221GivesTheInstitutionalContentToItsOrganizationAndLeavesTheCatalogShared() throws Exception {
    institutionalUpgrade("221");
  }

  @Test
  void institutionalContentUpgradeAlsoWorksThroughHead() throws Exception {
    institutionalUpgrade(null);
  }

  private void institutionalUpgrade(String target) throws Exception {
    try (PostgreSQLContainer<?> postgres = pgvector()) {
      postgres.start();
      flyway(postgres, "220").migrate();
      JdbcTemplate jdbc = jdbc(postgres);
      UUID template = UUID.fromString("10000000-0000-0000-0000-000000000001");
      UUID templateVersion = UUID.fromString("10000000-0000-0000-0000-000000000002");
      UUID registered = UUID.randomUUID();
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
          registered, OTHER_ORGANIZATION);
      UUID ownRubric = UUID.randomUUID();
      jdbc.update("insert into llm.rubric_families (id, scope, name, created_by_user_id)"
          + " values (?, 'PLATFORM', 'Propia', ?)", ownRubric, UUID.randomUUID());
      UUID golden = UUID.randomUUID();
      UUID goldenVersion = UUID.randomUUID();
      jdbc.update("insert into llm.golden_set_families (id, scope, name, created_by_user_id)"
          + " values (?, 'PLATFORM', 'Institucional', ?)", golden, UUID.randomUUID());
      jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, created_by_user_id)"
          + " values (?, ?, 1, ?)", goldenVersion, golden, UUID.randomUUID());
      jdbc.update("insert into llm.institutional_calibration_profiles"
          + " (golden_set_version_id, rubric_version_id, configured_by_user_id) values (?, ?, ?)",
          goldenVersion, templateVersion, UUID.randomUUID());
      jdbc.update("insert into llm.evaluator_skills (skill_key, name, description, tool_type, system_instruction)"
          + " values ('propia', 'Propia', 'd', 'STATIC_ANALYSIS', 'i')");
      jdbc.update("insert into llm.evaluator_skill_catalog_tags (normalized_name, display_name, tag_type)"
          + " values ('central', 'Central', 'CENTRAL'), ('propia', 'Propia', 'CUSTOM')");
      jdbc.update("insert into llm.course_institutional_adoption (course_id, rubric_version_id, decision,"
          + " decided_by_user_id, curso_cohorte_id) values (?, ?, 'ACCEPTED', ?, ?), (?, ?, 'ACCEPTED', ?, ?)",
          registered, templateVersion, UUID.randomUUID(), registered,
          UUID.randomUUID(), templateVersion, UUID.randomUUID(), UUID.randomUUID());

      flyway(postgres, target).migrate();

      assertThat(organizationOf(jdbc, "rubric_families", "id", template)).isNull();
      assertThat(organizationOf(jdbc, "rubric_families", "id", ownRubric)).isEqualTo(EXISTING_DATA_ORGANIZATION);
      assertThat(organizationOf(jdbc, "golden_set_families", "id", golden)).isEqualTo(EXISTING_DATA_ORGANIZATION);
      assertThat(jdbc.queryForList("select organization_id from llm.institutional_calibration_profiles",
          UUID.class)).containsExactly(EXISTING_DATA_ORGANIZATION);
      // V309 retira llm.evaluator_skills: tras migrar a la última versión sus filas viven en
      // llm.evaluator_skill_artifacts, con la misma organización.
      String skillTable = target != null ? "evaluator_skills" : "evaluator_skill_artifacts";
      assertThat(organizationOf(jdbc, skillTable, "skill_key", "code_quality")).isNull();
      assertThat(organizationOf(jdbc, skillTable, "skill_key", "propia"))
          .isEqualTo(EXISTING_DATA_ORGANIZATION);
      assertThat(organizationOf(jdbc, "evaluator_skill_catalog_tags", "normalized_name", "central")).isNull();
      assertThat(organizationOf(jdbc, "evaluator_skill_catalog_tags", "normalized_name", "propia"))
          .isEqualTo(EXISTING_DATA_ORGANIZATION);
      if (target != null) {
        assertThat(jdbc.queryForList("select organization_id from llm.course_institutional_adoption",
            UUID.class)).containsExactlyInAnyOrder(OTHER_ORGANIZATION, EXISTING_DATA_ORGANIZATION);
      } else {
        // V306 retira la tabla de adopción: tras migrar hasta la última versión ya no existe.
        assertThat(jdbc.queryForObject("select to_regclass('llm.course_institutional_adoption') is null",
            Boolean.class)).isTrue();
      }

      jdbc.update("insert into llm.institutional_calibration_profiles (organization_id, golden_set_version_id,"
          + " rubric_version_id, configured_by_user_id) values (?, ?, ?, ?)",
          OTHER_ORGANIZATION, goldenVersion, templateVersion, UUID.randomUUID());
      jdbc.update("insert into llm.evaluator_skill_catalog_tags (organization_id, normalized_name, display_name)"
          + " values (?, 'propia', 'Propia')", OTHER_ORGANIZATION);
      assertThatThrownBy(() -> jdbc.update("insert into llm.evaluator_skill_catalog_tags"
          + " (normalized_name, display_name) values ('central', 'Otra')"))
          .hasMessageContaining("evaluator_skill_catalog_tags_org_name_uq");
      assertThatThrownBy(() -> jdbc.update("insert into llm.golden_set_families (scope, name, created_by_user_id)"
          + " values ('PLATFORM', 'Sin dueño', ?)", UUID.randomUUID()))
          .hasMessageContaining("organization_id");
    }
  }

  private static UUID organizationOf(JdbcTemplate jdbc, String table, String key, String id) {
    return jdbc.queryForObject(
        "select organization_id from llm." + table + " where " + key + " = ?", UUID.class, id);
  }

  private static PostgreSQLContainer<?> pgvector() {
    return new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  }

  private static UUID credential(JdbcTemplate jdbc, String scope, UUID course, UUID organization, String name) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, course_cohort_id, organization_id)"
            + " values ('fake', ?, ?, ?, 'x', ?, cast(? as llm.provider_credential_scope), ?, ?) returning id",
        UUID.class, name, new byte[] {0}, new byte[] {0}, UUID.randomUUID(), scope, course, organization);
  }

  private static UUID organizationOf(JdbcTemplate jdbc, String table, String key, UUID id) {
    return jdbc.queryForObject(
        "select organization_id from llm." + table + " where " + key + " = ?", UUID.class, id);
  }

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
          "insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
              + " updated_at) values (?, 'authoring', ?, true, now())",
          EXISTING_DATA_ORGANIZATION, deployment);
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
          + " on conflict do nothing", cohort, EXISTING_DATA_ORGANIZATION);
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
            + " created_by_user_id, state, scope, course_cohort_id) values (?, 'fake', 'fake', '{}'::jsonb, ?, ?,"
            + " 'fake', ?, 'ACTIVE', 'COURSE', ?)",
        credential,
        new byte[] {0},
        new byte[] {0},
        teacher,
        cohort);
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
    return flyway(postgres, target, EXISTING_DATA_ORGANIZATION.toString());
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target, String existingOrganization) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", existingOrganization));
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
