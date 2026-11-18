package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** V276 on a V270 database with data: the agent stops inheriting from the tutor and keeps working
 * exactly as before, because it receives a copy of the tutor's policy and model. Nothing that already
 * existed is overwritten, except a disabled agent model row, which used to mean "use the tutor" and
 * takes the tutor's model; an agent that already had its own model (production) is left alone. */
class AgentOwnPolicyMigrationIT {
  private static final String BEFORE = "270";
  private static final String REASON_PREFIX = "Separación del agente del tutor (V276)";
  /** Organization of the existing data: an unregistered course belongs to it. */
  private static final UUID PROD_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID INHERITING_ORG = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final UUID MODELESS_AGENT_ROW_ORG = UUID.fromString("c0000000-0000-4000-8000-00000000000c");
  private static final UUID NO_TUTOR_ORG = UUID.fromString("d0000000-0000-4000-8000-00000000000d");
  private static final UUID DISABLED_AGENT_ORG = UUID.fromString("e0000000-0000-4000-8000-00000000000e");

  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;

  @BeforeAll
  static void startDatabase() {
    postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
    postgres.start();
    jdbc = new JdbcTemplate(new DriverManagerDataSource(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
  }

  @AfterAll
  static void stopDatabase() {
    if (postgres != null) {
      postgres.stop();
    }
  }

  @BeforeEach
  void databaseBeforeTheMigration() {
    jdbc.execute("drop schema if exists llm cascade");
    jdbc.execute("drop schema if exists legacy_v1 cascade");
    flyway(BEFORE).migrate();
  }

  @Test
  void anAgentRowWithoutModeTakesTheModeAndThePendingChangeOfTheTutor() {
    UUID requester = UUID.randomUUID();
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, fallback_to_org,"
        + " pending_mode, pending_effective_at, pending_requested_by, pending_requested_at)"
        + " values (?, 'tutor', 'TEACHER_KEY_ONLY', true, 'OFF', '2027-01-01T00:00:00Z', ?, '2026-11-01T00:00:00Z')",
        MODELESS_AGENT_ROW_ORG, requester);
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, fallback_to_org,"
        + " ai_hold_hours) values (?, 'agent', null, false, 24)", MODELESS_AGENT_ROW_ORG);
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, fallback_to_org)"
        + " values (?, 'agent', null, true)", NO_TUTOR_ORG);

    migrate();

    assertThat(policy(MODELESS_AGENT_ROW_ORG, "agent"))
        .as("mode and pending change of the tutor; its own fallback and hold hours are kept")
        .containsEntry("mode", "TEACHER_KEY_ONLY").containsEntry("fallback_to_org", false)
        .containsEntry("ai_hold_hours", 24).containsEntry("pending_mode", "OFF")
        .containsEntry("pending_requested_by", requester).containsEntry("version", 2);
    assertThat(policy(MODELESS_AGENT_ROW_ORG, "agent").get("pending_effective_at"))
        .isEqualTo(policy(MODELESS_AGENT_ROW_ORG, "tutor").get("pending_effective_at"));
    assertThat(policy(NO_TUTOR_ORG, "agent")).as("without a tutor row: ORGANIZATION")
        .containsEntry("mode", "ORGANIZATION").containsEntry("pending_mode", null);
    assertThat(policy(MODELESS_AGENT_ROW_ORG, "tutor")).as("the tutor row is not touched")
        .containsEntry("mode", "TEACHER_KEY_ONLY").containsEntry("version", 1);
    assertThat(history()).containsExactlyInAnyOrder(
        MODELESS_AGENT_ROW_ORG + "/agent/CHANGED/null/TEACHER_KEY_ONLY/null",
        NO_TUTOR_ORG + "/agent/CHANGED/null/ORGANIZATION/null");
  }

  @Test
  void anOrganizationWithoutAgentRowGetsACopyOfTheTutorPolicy() {
    UUID requester = UUID.randomUUID();
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, fallback_to_org,"
        + " fallback_cap_usd, fallback_cap_period, ai_hold_hours, pending_mode, pending_effective_at,"
        + " pending_requested_by, pending_requested_at, version) values (?, 'tutor', 'ORGANIZATION', true, 12.5,"
        + " 'MONTH', 48, 'TEACHER_KEY_ONLY', '2027-02-01T00:00:00Z', ?, '2026-11-02T00:00:00Z', 7)",
        INHERITING_ORG, requester);
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, fallback_to_org)"
        + " values (?, 'evaluator', 'OFF', true)", INHERITING_ORG);

    migrate();

    var agent = policy(INHERITING_ORG, "agent");
    assertThat(agent).containsEntry("mode", "ORGANIZATION").containsEntry("fallback_to_org", true)
        .containsEntry("fallback_cap_period", "MONTH").containsEntry("ai_hold_hours", 48)
        .containsEntry("pending_mode", "TEACHER_KEY_ONLY").containsEntry("pending_requested_by", requester)
        .containsEntry("version", 1);
    assertThat(agent.get("fallback_cap_usd").toString()).isEqualTo("12.5000");
    assertThat(agent.get("pending_effective_at"))
        .isEqualTo(policy(INHERITING_ORG, "tutor").get("pending_effective_at"));
    assertThat(policy(INHERITING_ORG, "tutor")).as("the tutor row is not touched").containsEntry("version", 7);
    assertThat(functionsWithPolicy(INHERITING_ORG)).as("only the tutor is copied")
        .containsExactlyInAnyOrder("tutor", "evaluator", "agent");
    assertThat(history()).containsExactly(INHERITING_ORG + "/agent/CHANGED/null/ORGANIZATION/null");
    assertThat(jdbc.queryForObject("select reason from llm.function_availability_policy_history", String.class))
        .startsWith(REASON_PREFIX);
  }

  @Test
  void activeTutorCourseExceptionsAreCopiedToTheAgent() {
    UUID active = UUID.randomUUID();
    UUID removed = UUID.randomUUID();
    UUID evaluatorOnly = UUID.randomUUID();
    jdbc.update("insert into llm.course_function_policy (organization_id, course_cohort_id, function, mode,"
        + " fallback_to_org, fallback_cap_usd, fallback_cap_period, ai_hold_hours, version)"
        + " values (?, ?, 'tutor', 'OFF', true, 3, 'WEEK', 12, 4)", INHERITING_ORG, active);
    jdbc.update("insert into llm.course_function_policy (organization_id, course_cohort_id, function, mode,"
        + " active, deactivated_at) values (?, ?, 'tutor', 'OFF', false, now())", INHERITING_ORG, removed);
    jdbc.update("insert into llm.course_function_policy (organization_id, course_cohort_id, function, mode)"
        + " values (?, ?, 'evaluator', 'OFF')", INHERITING_ORG, evaluatorOnly);

    migrate();

    assertThat(jdbc.queryForList("select course_cohort_id from llm.course_function_policy where function = 'agent'",
        UUID.class)).as("only the active tutor exception").containsExactly(active);
    assertThat(jdbc.queryForMap("select mode, fallback_to_org, fallback_cap_period, ai_hold_hours, active, version,"
        + " pending_mode from llm.course_function_policy where function = 'agent'"))
        .containsEntry("mode", "OFF").containsEntry("fallback_to_org", true)
        .containsEntry("fallback_cap_period", "WEEK").containsEntry("ai_hold_hours", 12)
        .containsEntry("active", true).containsEntry("version", 1).containsEntry("pending_mode", null);
    assertThat(jdbc.queryForObject("select version from llm.course_function_policy where function = 'tutor'"
        + " and course_cohort_id = ?", Integer.class, active)).as("the tutor exception is not touched").isEqualTo(4);
    assertThat(history()).containsExactly(INHERITING_ORG + "/agent/CHANGED/null/OFF/" + active);
  }

  @Test
  void theAgentReceivesThePrincipalModelOfTheTutorWhereItInherited() {
    UUID tutorModel = assign(INHERITING_ORG, "tutor", true);
    UUID backup = deployment(INHERITING_ORG);
    jdbc.update("insert into llm.function_model_backups (organization_id, function, priority, model_deployment_id)"
        + " values (?, 'tutor', 1, ?)", INHERITING_ORG, backup);
    UUID courseWithTutor = course(INHERITING_ORG);
    UUID courseTutorModel = assignCourse(courseWithTutor, "tutor", INHERITING_ORG, true);
    jdbc.update("insert into llm.course_function_model_backups (course_cohort_id, function, priority,"
        + " model_deployment_id) values (?, 'tutor', 1, ?)", courseWithTutor, backup);
    UUID courseWithAgent = course(INHERITING_ORG);
    assignCourse(courseWithAgent, "tutor", INHERITING_ORG, true);
    UUID ownAgentModel = assignCourse(courseWithAgent, "agent", INHERITING_ORG, true);
    UUID courseWithDisabledTutor = course(INHERITING_ORG);
    UUID disabledTutorModel = assignCourse(courseWithDisabledTutor, "tutor", INHERITING_ORG, false);
    course(INHERITING_ORG);

    migrate();

    assertThat(global(INHERITING_ORG, "agent")).as("global agent row with the tutor principal")
        .containsEntry("model_deployment_id", tutorModel).containsEntry("enabled", true);
    assertThat(jdbc.queryForObject("select count(*) from llm.function_model_backups where function = 'agent'",
        Integer.class)).as("the agent takes no backups").isZero();
    assertThat(courseRow(courseWithTutor, "agent")).as("course tutor model copied to the agent")
        .containsEntry("model_deployment_id", courseTutorModel).containsEntry("enabled", true)
        .containsEntry("activation_state", "ACTIVE").containsEntry("previous_model_deployment_id", null);
    assertThat(jdbc.queryForObject("select count(*) from llm.course_function_model_backups where function = 'agent'",
        Integer.class)).isZero();
    assertThat(courseRow(courseWithAgent, "agent")).as("an existing course agent row is kept")
        .containsEntry("model_deployment_id", ownAgentModel);
    assertThat(courseRow(courseWithDisabledTutor, "agent")).as("a disabled tutor stays disabled for the agent")
        .containsEntry("model_deployment_id", disabledTutorModel).containsEntry("enabled", false);
    assertThat(jdbc.queryForObject("select count(*) from llm.course_function_model_config where function = 'agent'",
        Integer.class)).as("a course without tutor row gets nothing").isEqualTo(3);
    assertThat(global(INHERITING_ORG, "tutor")).containsEntry("model_deployment_id", tutorModel);
  }

  @Test
  void aDisabledGlobalAgentRowTakesTheGlobalTutorModelBecauseTheAgentWasUsingTheTutor() {
    UUID tutorModel = assign(DISABLED_AGENT_ORG, "tutor", true);
    assign(DISABLED_AGENT_ORG, "agent", false);
    course(DISABLED_AGENT_ORG);

    migrate();

    assertThat(global(DISABLED_AGENT_ORG, "agent")).as("disabled meant using the tutor: now written down")
        .containsEntry("model_deployment_id", tutorModel).containsEntry("enabled", true);
    assertThat(global(DISABLED_AGENT_ORG, "tutor")).containsEntry("model_deployment_id", tutorModel)
        .containsEntry("enabled", true);
    assertThat(courseAgentRows()).as("a course without rows keeps following the global one").isZero();
  }

  @Test
  void aCourseWithItsOwnTutorAndNoAgentRowGetsTheCourseTutorModelUnderADisabledGlobalAgent() {
    UUID tutorModel = assign(DISABLED_AGENT_ORG, "tutor", true);
    assign(DISABLED_AGENT_ORG, "agent", false);
    UUID course = course(DISABLED_AGENT_ORG);
    UUID courseTutorModel = assignCourse(course, "tutor", DISABLED_AGENT_ORG, true);

    migrate();

    assertThat(courseRow(course, "agent")).containsEntry("model_deployment_id", courseTutorModel)
        .containsEntry("enabled", true).containsEntry("activation_state", "ACTIVE");
    assertThat(global(DISABLED_AGENT_ORG, "agent")).containsEntry("model_deployment_id", tutorModel)
        .containsEntry("enabled", true);
    assertThat(courseRow(course, "tutor")).as("the tutor row is not touched")
        .containsEntry("model_deployment_id", courseTutorModel).containsEntry("enabled", true);
  }

  @Test
  void aDisabledCourseAgentRowTakesTheTutorOfThatCourseEvenWithAnEnabledGlobalAgent() {
    UUID tutorModel = assign(DISABLED_AGENT_ORG, "tutor", true);
    UUID agentModel = assign(DISABLED_AGENT_ORG, "agent", true);
    UUID courseWithTutor = course(DISABLED_AGENT_ORG);
    UUID courseTutorModel = assignCourse(courseWithTutor, "tutor", DISABLED_AGENT_ORG, true);
    assignCourse(courseWithTutor, "agent", DISABLED_AGENT_ORG, false);
    UUID courseWithoutTutor = course(DISABLED_AGENT_ORG);
    assignCourse(courseWithoutTutor, "agent", DISABLED_AGENT_ORG, false);
    UUID courseWithEnabledAgent = course(DISABLED_AGENT_ORG);
    UUID ownAgentModel = assignCourse(courseWithEnabledAgent, "agent", DISABLED_AGENT_ORG, true);

    migrate();

    assertThat(courseRow(courseWithTutor, "agent")).as("the course row ruled, disabled: tutor of the course")
        .containsEntry("model_deployment_id", courseTutorModel).containsEntry("enabled", true);
    assertThat(courseRow(courseWithoutTutor, "agent")).as("no course tutor: the global tutor, not the global agent")
        .containsEntry("model_deployment_id", tutorModel).containsEntry("enabled", true);
    assertThat(courseRow(courseWithEnabledAgent, "agent")).as("an enabled agent row is never touched")
        .containsEntry("model_deployment_id", ownAgentModel).containsEntry("enabled", true);
    assertThat(global(DISABLED_AGENT_ORG, "agent")).as("the enabled global agent row is never touched")
        .containsEntry("model_deployment_id", agentModel).containsEntry("enabled", true);
    assertThat(courseAgentRows()).isEqualTo(3);
  }

  @Test
  void courseAndGlobalAgentRowsBothDisabledTakeTheTutorOfEachScope() {
    UUID tutorModel = assign(DISABLED_AGENT_ORG, "tutor", true);
    assign(DISABLED_AGENT_ORG, "agent", false);
    UUID courseWithTutor = course(DISABLED_AGENT_ORG);
    UUID courseTutorModel = assignCourse(courseWithTutor, "tutor", DISABLED_AGENT_ORG, true);
    assignCourse(courseWithTutor, "agent", DISABLED_AGENT_ORG, false);
    UUID courseWithoutTutor = course(DISABLED_AGENT_ORG);
    assignCourse(courseWithoutTutor, "agent", DISABLED_AGENT_ORG, false);
    // Fila heredada de un curso sin registrar (anterior a V223): sin organización propia.
    UUID unregistered = UUID.randomUUID();
    UUID prodTutorModel = assign(PROD_ORG, "tutor", true);
    jdbc.execute("alter table llm.course_function_model_config disable trigger zz_require_organization_id");
    assignCourse(unregistered, "agent", PROD_ORG, false);
    jdbc.execute("alter table llm.course_function_model_config enable trigger zz_require_organization_id");

    migrate();

    assertThat(global(DISABLED_AGENT_ORG, "agent")).containsEntry("model_deployment_id", tutorModel)
        .containsEntry("enabled", true);
    assertThat(courseRow(courseWithTutor, "agent")).containsEntry("model_deployment_id", courseTutorModel)
        .containsEntry("enabled", true);
    assertThat(courseRow(courseWithoutTutor, "agent")).containsEntry("model_deployment_id", tutorModel)
        .containsEntry("enabled", true);
    assertThat(courseRow(unregistered, "agent")).as("an unregistered course is of the existing-data organization")
        .containsEntry("model_deployment_id", prodTutorModel).containsEntry("enabled", true);
    assertThat(jdbc.queryForObject("select organization_id from llm.course_function_model_config"
        + " where course_cohort_id = ? and function = 'agent'", UUID.class, unregistered))
        .as("the legacy row keeps its missing organization").isNull();
  }

  @Test
  void aDisabledAgentRowWhoseTutorCouldNotServeStaysAsItWasBecauseTheAgentWasAlreadyOff() {
    UUID disabledTutorModel = assign(DISABLED_AGENT_ORG, "tutor", false);
    UUID disabledAgentModel = assign(DISABLED_AGENT_ORG, "agent", false);
    UUID course = course(DISABLED_AGENT_ORG);
    UUID disabledCourseAgentModel = assignCourse(course, "agent", DISABLED_AGENT_ORG, false);
    UUID tutorlessAgentModel = assign(NO_TUTOR_ORG, "agent", false);

    migrate();

    assertThat(global(DISABLED_AGENT_ORG, "agent")).containsEntry("model_deployment_id", disabledAgentModel)
        .containsEntry("enabled", false);
    assertThat(courseRow(course, "agent")).containsEntry("model_deployment_id", disabledCourseAgentModel)
        .containsEntry("enabled", false);
    assertThat(global(NO_TUTOR_ORG, "agent")).as("without a tutor there is nothing to take")
        .containsEntry("model_deployment_id", tutorlessAgentModel).containsEntry("enabled", false);
    assertThat(global(DISABLED_AGENT_ORG, "tutor")).containsEntry("model_deployment_id", disabledTutorModel)
        .containsEntry("enabled", false);
  }

  @Test
  void anAgentWithItsOwnGlobalModelAndNoPoliciesIsLeftUntouched() {
    UUID tutorModel = assign(PROD_ORG, "tutor", true);
    UUID agentModel = assign(PROD_ORG, "agent", true);
    UUID registered = course(PROD_ORG);
    assignCourse(registered, "tutor", PROD_ORG, true);
    // Fila heredada de un curso sin registrar (anterior a V223): sin organización propia.
    UUID unregistered = UUID.randomUUID();
    jdbc.execute("alter table llm.course_function_model_config disable trigger zz_require_organization_id");
    assignCourse(unregistered, "tutor", PROD_ORG, true);
    jdbc.execute("alter table llm.course_function_model_config enable trigger zz_require_organization_id");
    List<Map<String, Object>> globalBefore = jdbc.queryForList(
        "select * from llm.function_model_config order by organization_id, function");
    List<Map<String, Object>> coursesBefore = jdbc.queryForList(
        "select * from llm.course_function_model_config order by course_cohort_id, function");

    migrate();

    assertThat(jdbc.queryForList("select * from llm.function_model_config order by organization_id, function"))
        .isEqualTo(globalBefore);
    assertThat(jdbc.queryForList(
        "select * from llm.course_function_model_config order by course_cohort_id, function"))
        .as("the agent already resolved to its own global model, also in an unregistered course")
        .isEqualTo(coursesBefore);
    assertThat(global(PROD_ORG, "agent")).containsEntry("model_deployment_id", agentModel);
    assertThat(global(PROD_ORG, "tutor")).containsEntry("model_deployment_id", tutorModel);
    assertThat(count("function_availability_policy")).isZero();
    assertThat(count("course_function_policy")).isZero();
    assertThat(count("function_availability_policy_history")).isZero();
  }

  @Test
  void theAgentAcceptsItsOwnModeAndEveryRowNeedsOne() {
    migrate();
    UUID course = UUID.randomUUID();

    assertThatCode(() -> jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode)"
        + " values (?, 'agent', 'TEACHER_KEY_ONLY')", INHERITING_ORG)).doesNotThrowAnyException();
    assertThatCode(() -> jdbc.update("insert into llm.course_function_policy (organization_id, course_cohort_id,"
        + " function, mode) values (?, ?, 'agent', 'OFF')", INHERITING_ORG, course)).doesNotThrowAnyException();
    assertRejected("agent without mode", "insert into llm.function_availability_policy (organization_id, function,"
        + " mode) values ('" + NO_TUTOR_ORG + "', 'agent', null)");
    assertRejected("any function without mode", "insert into llm.function_availability_policy (organization_id,"
        + " function, mode) values ('" + NO_TUTOR_ORG + "', 'evaluator', null)");
    assertRejected("social moderation has no course exception", "insert into llm.course_function_policy"
        + " (organization_id, course_cohort_id, function, mode) values ('" + INHERITING_ORG + "', '" + course
        + "', 'social_moderation', 'OFF')");
    assertThat(jdbc.queryForList("select conname from pg_constraint where conrelid ="
        + " 'llm.function_availability_policy'::regclass", String.class))
        .contains("function_availability_policy_mode_required_chk")
        .doesNotContain("function_availability_policy_agent_mode_chk");
  }

  private static void migrate() {
    Flyway head = flyway(null);
    head.migrate();
    assertThat(head.info().current().getVersion().getVersion()).isEqualTo(lastClasspathVersion(head));
    head.validate();
  }

  private static String lastClasspathVersion(Flyway flyway) {
    var all = flyway.info().all();
    return all[all.length - 1].getVersion().getVersion();
  }

  private static void assertRejected(String why, String sql) {
    assertThatThrownBy(() -> jdbc.execute(sql)).as(why).isInstanceOf(DataAccessException.class);
  }

  private static Map<String, Object> policy(UUID organization, String function) {
    return jdbc.queryForMap("select mode, fallback_to_org, fallback_cap_usd, fallback_cap_period, ai_hold_hours,"
        + " pending_mode, pending_effective_at, pending_requested_by, version"
        + " from llm.function_availability_policy where organization_id = ? and function = ?", organization, function);
  }

  private static List<String> functionsWithPolicy(UUID organization) {
    return jdbc.queryForList("select function from llm.function_availability_policy where organization_id = ?",
        String.class, organization);
  }

  private static List<String> history() {
    return jdbc.query("select organization_id || '/' || function || '/' || action || '/'"
        + " || coalesce(previous_mode, 'null') || '/' || new_mode || '/' || coalesce(course_cohort_id::text, 'null')"
        + " from llm.function_availability_policy_history order by seq", (rs, row) -> rs.getString(1));
  }

  private static Map<String, Object> global(UUID organization, String function) {
    return jdbc.queryForMap("select model_deployment_id, enabled from llm.function_model_config"
        + " where organization_id = ? and function = ?", organization, function);
  }

  private static Map<String, Object> courseRow(UUID course, String function) {
    return jdbc.queryForMap("select model_deployment_id, enabled, activation_state, previous_model_deployment_id"
        + " from llm.course_function_model_config where course_cohort_id = ? and function = ?", course, function);
  }

  private static int courseAgentRows() {
    return jdbc.queryForObject("select count(*) from llm.course_function_model_config where function = 'agent'",
        Integer.class);
  }

  private static int count(String table) {
    return jdbc.queryForObject("select count(*) from llm." + table, Integer.class);
  }

  private static UUID course(UUID organization) {
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course,
        organization);
    return course;
  }

  private static UUID assign(UUID organization, String function, boolean enabled) {
    UUID deployment = deployment(organization);
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled)"
        + " values (?, ?, ?, ?)", organization, function, deployment, enabled);
    return deployment;
  }

  private static UUID assignCourse(UUID course, String function, UUID organization, boolean enabled) {
    UUID deployment = deployment(organization);
    jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function, model_deployment_id,"
        + " enabled) values (?, ?, ?, ?)", course, function, deployment, enabled);
    return deployment;
  }

  private static UUID deployment(UUID organization) {
    UUID credential = jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, organization_id) values ('fake', ?, ?, ?, 'x', ?, 'GLOBAL', ?)"
            + " returning id", UUID.class, UUID.randomUUID().toString(), new byte[] {0}, new byte[] {0},
        UUID.randomUUID(), organization);
    return jdbc.queryForObject(
        "insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities) values (gen_random_uuid(), ?, 'fake', '1', ?, '1', '{}'::jsonb)"
            + " returning id", UUID.class, credential, "m" + UUID.randomUUID());
  }

  private static Flyway flyway(String target) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", PROD_ORG.toString()));
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }
}
