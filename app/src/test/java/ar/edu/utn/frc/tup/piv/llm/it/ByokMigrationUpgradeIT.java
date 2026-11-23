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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Upgrades a real PostgreSQL database from the develop schema (V244) through V248 to V255 and
 * checks that the new migrations apply on top of it and keep the constraints V249 introduced. */
class ByokMigrationUpgradeIT {

  private static final String DEVELOP_HEAD = "244";
  private static final String STUDENT_SCOPE_AND_TABLES = "249";
  private static final UUID ORGANIZATION = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID OTHER_ORGANIZATION = UUID.fromString("b0000000-0000-4000-8000-000000000002");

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
  void freshDatabase() {
    jdbc.execute("drop schema if exists llm cascade");
    jdbc.execute("drop schema if exists legacy_v1 cascade");
  }

  @Test
  void v248AndV249RunInSeparateTransactionsOnTopOfTheDevelopSchema() {
    flyway(DEVELOP_HEAD).migrate();
    assertThat(appliedVersions()).endsWith("244");

    flyway(STUDENT_SCOPE_AND_TABLES).migrate();

    assertThat(appliedVersions()).endsWith("244,248,249");
    List<String> transactions = jdbc.queryForList(
        "select xmin::text from llm.flyway_schema_history where version in ('248', '249') order by version",
        String.class);
    assertThat(transactions).hasSize(2).doesNotHaveDuplicates();
  }

  @Test
  void theNewMigrationsApplyOnTheDevelopSchemaAndValidate() {
    flyway(DEVELOP_HEAD).migrate();

    Flyway head = flyway(null);
    head.migrate();

    assertThat(head.info().pending()).isEmpty();
    assertThat(head.info().current().getVersion().getVersion()).isEqualTo("335");
    assertThat(appliedVersions()).endsWith("244,248,249,250,251,252,253,254,255,256,258,259,260,261,262,263,264,265,266,267,270,271,272,273,274,276,277,278,279,280,281,282,286,288,289,290,291,292,293,294,295,300,301,302,303,304,305,306,307,308,309,310,311,312,313,314,315,316,317,318,319,320,321,322,323,324,325,326,327,328,329,330,331,332,333,334,335");
    head.validate();
    assertThat(tables()).contains("function_mode", "byok_enabled_model", "student_key_action_count");
  }


  @Test
  void developHeadV306UpgradesCleanlyWithoutOutOfOrderAndAppliesAllEvaluatorMigrationsAbove306() {
    flyway("306").migrate();
    assertThat(appliedVersions()).endsWith("306");

    Flyway head = flyway(null);
    assertThat(head.getConfiguration().isOutOfOrder()).isFalse();
    var result = head.migrate();

    assertThat(head.info().pending()).isEmpty();
    head.validate();
    assertThat(head.info().current().getVersion().getVersion()).isEqualTo("335");
    // V307 a V327 (evaluador sostenible), V328–V329 (key y tope diario del cuaderno), V330 (tool calling
    // verificado) y V331 (plan del resumen y PDF del cuaderno, SDD 22).
    // V332 schedules fallback settings; V333 stores the notebook model choice; V334 is BYOK catalog-only; V335 marks student-key turns.
    assertThat(result.migrationsExecuted).isEqualTo(28);
    List<Integer> appliedAbove306 = jdbc.queryForList(
        "select version::int from llm.flyway_schema_history where success and version is not null"
            + " and version::int > 306 order by installed_rank",
        Integer.class);
    assertThat(appliedAbove306).containsExactly(
        307, 308, 309, 310, 311, 312, 313, 314, 315, 316, 317, 318, 319, 320, 321, 322, 323, 324, 325, 326, 327, 328, 329, 330, 331, 332, 333, 334, 335);
  }

  @Test
  void v302PreservesExistingDeploymentsAndSettings() {
    flyway("301").migrate();
    UUID credential = credential("GLOBAL", null, ORGANIZATION, "Existing");
    UUID deployment = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, 'fake', '1', 'existing', 'v1',"
        + " '{}'::jsonb, 'CANDIDATE')", deployment, credential);
    jdbc.update("insert into llm.student_key_settings (organization_id, enabled, updated_by, updated_at)"
        + " values (?, true, ?, '2026-01-01T00:00:00Z')", ORGANIZATION, actor);
    var beforeDeployment = jdbc.queryForMap("select * from llm.model_deployments where id=?", deployment);
    var beforeSettings = jdbc.queryForMap("select * from llm.student_key_settings where organization_id=?", ORGANIZATION);

    flyway(null).migrate();

    var afterDeployment = jdbc.queryForMap("select * from llm.model_deployments where id=?", deployment);
    var afterSettings = jdbc.queryForMap("select * from llm.student_key_settings where organization_id=?", ORGANIZATION);
    assertThat(afterDeployment).containsAllEntriesOf(beforeDeployment)
        .containsEntry("byok_provider_id", null).containsEntry("byok_course_cohort_id", null);
    assertThat(afterSettings).containsAllEntriesOf(beforeSettings).containsEntry("teachers_can_add", false);
  }
  @Test
  void aStudentCredentialRequiresAnOrganization() {
    flyway(null).migrate();

    assertThatThrownBy(() -> credential("STUDENT", UUID.randomUUID(), null, "Asistente OpenAI"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> credential("STUDENT", null, ORGANIZATION, "Asistente OpenAI"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(credential("STUDENT", UUID.randomUUID(), ORGANIZATION, "Asistente OpenAI")).isNotNull();
  }

  @Test
  void twoStudentsKeepTheSameCredentialName() {
    flyway(null).migrate();

    UUID first = credential("STUDENT", UUID.randomUUID(), ORGANIZATION, "Asistente OpenAI");
    UUID second = credential("STUDENT", UUID.randomUUID(), ORGANIZATION, "asistente openai");

    assertThat(first).isNotEqualTo(second);
  }

  @Test
  void theUniqueNameIndexStillExcludesUserAndStudentButHoldsTheOtherScopes() {
    flyway(null).migrate();

    assertThat(indexDefinition("provider_credentials_name_per_organization_uq"))
        .contains("NULLS NOT DISTINCT", "lower")
        .contains("USER").contains("STUDENT");
    credential("USER", UUID.randomUUID(), null, "Mi key");
    credential("USER", UUID.randomUUID(), null, "Mi key");

    credential("GLOBAL", null, ORGANIZATION, "Plataforma");
    assertThatThrownBy(() -> credential("GLOBAL", null, ORGANIZATION, "plataforma"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(credential("GLOBAL", null, OTHER_ORGANIZATION, "Plataforma")).isNotNull();
  }

  @Test
  void rowsWrittenAtV249SurviveTheUpgradeAndGetTheHardeningDefaults() {
    flyway(STUDENT_SCOPE_AND_TABLES).migrate();
    UUID student = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID openai = credential("STUDENT", student, ORGANIZATION, "Asistente OpenAI");
    UUID gemini = credential("STUDENT", student, ORGANIZATION, "Asistente Gemini");
    insertKey(student, "openai", openai, "2026-01-01T00:00:00Z");
    insertKey(student, "gemini", gemini, "2026-02-01T00:00:00Z");
    jdbc.update("insert into llm.course_student_key_policy values (?, ?, 'STUDENT_THEN_SYSTEM',"
        + " 'SYSTEM_ONLY', ?, now())", ORGANIZATION, course, UUID.randomUUID());
    jdbc.update("insert into llm.course_student_key_model values (?, ?, 'openai', 'gpt-x', ?, 1)",
        ORGANIZATION, course, UUID.randomUUID());
    jdbc.update("insert into llm.assistant_turn_credential (organization_id, turn_id, student_id,"
        + " credential_scope, created_at) values (?, 'turn-1', ?, 'PLATFORM', now())",
        ORGANIZATION, student);

    flyway(null).migrate();

    assertThat(jdbc.queryForList(
        "select provider || ':' || priority || ':' || consecutive_failures || ':' || secret_version"
            + " from llm.student_assistant_key order by priority", String.class))
        .containsExactly("openai:1:0:1", "gemini:2:0:1");
    assertThat(jdbc.queryForObject("select function from llm.course_student_key_model", String.class))
        .isEqualTo("code_agent");
    assertThat(jdbc.queryForMap("select attempt_id, secret_version, key_role from llm.assistant_turn_credential"))
        .containsEntry("attempt_id", null).containsEntry("secret_version", null);
  }

  @Test
  void theHardenedKeyTablesKeepTheirConstraints() {
    flyway(null).migrate();
    UUID student = UUID.randomUUID();
    UUID credential = credential("STUDENT", student, ORGANIZATION, "Asistente OpenAI");
    insertKey(student, "openai", credential, "2026-01-01T00:00:00Z");

    assertThatThrownBy(() -> jdbc.update("update llm.student_assistant_key set status = 'BROKEN'"))
        .isInstanceOf(DataIntegrityViolationException.class);
    jdbc.update("update llm.student_assistant_key set status = 'SUSPENDED', suspended_at = now()");
    assertThatThrownBy(() -> jdbc.update("update llm.student_assistant_key set consecutive_failures = -1"))
        .isInstanceOf(DataIntegrityViolationException.class);
    UUID backup = credential("STUDENT", student, ORGANIZATION, "Asistente Gemini");
    assertThatThrownBy(() -> insertKey(student, "gemini", backup, "2026-02-01T00:00:00Z"))
        .as("same priority for the same student").isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update("insert into llm.function_mode values (?, 'chat', 'OFF', ?, now())",
        ORGANIZATION, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(() -> jdbc.update("insert into llm.student_key_action_count values"
        + " (?, ?, 'SAVE', now(), -1)", ORGANIZATION, student))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void theTurnCredentialAllowsTheSameTurnInDifferentAttemptsButNotTwice() {
    flyway(null).migrate();
    UUID student = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();

    insertTurn(student, attempt, "turn-1");
    insertTurn(student, UUID.randomUUID(), "turn-1");
    assertThatThrownBy(() -> insertTurn(student, attempt, "turn-1"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatCode(() -> insertTurn(student, null, "turn-2")).doesNotThrowAnyException();
    assertThatThrownBy(() -> insertTurn(student, null, "turn-2"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private void insertTurn(UUID student, UUID attempt, String turn) {
    jdbc.update("insert into llm.assistant_turn_credential (organization_id, turn_id, student_id,"
        + " attempt_id, credential_scope, created_at) values (?, ?, ?, ?, 'PLATFORM', now())",
        ORGANIZATION, turn, student, attempt);
  }

  private void insertKey(UUID student, String provider, UUID credential, String createdAt) {
    jdbc.update("insert into llm.student_assistant_key (id, organization_id, student_id, provider,"
        + " credential_id, status, consent_version, consent_accepted_at, created_at)"
        + " values (?, ?, ?, ?, ?, 'ACTIVE', 'v1', now(), cast(? as timestamptz))",
        UUID.randomUUID(), ORGANIZATION, student, provider, credential, createdAt);
  }

  private UUID credential(String scope, UUID owner, UUID organization, String name) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id, organization_id)"
            + " values ('fake', ?, ?, ?, 'x', ?, cast(? as llm.provider_credential_scope), ?, ?) returning id",
        UUID.class, name, new byte[] {0}, new byte[] {0}, UUID.randomUUID(), scope, owner, organization);
  }

  private String indexDefinition(String name) {
    return jdbc.queryForObject(
        "select indexdef from pg_indexes where schemaname = 'llm' and indexname = ?", String.class, name);
  }

  private List<String> tables() {
    return jdbc.queryForList(
        "select table_name from information_schema.tables where table_schema = 'llm'", String.class);
  }

  private String appliedVersions() {
    return String.join(",", jdbc.queryForList(
        "select version from llm.flyway_schema_history where success and version is not null"
            + " and version::int >= 244 order by installed_rank", String.class));
  }

  private static Flyway flyway(String target) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", ORGANIZATION.toString()));
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }
}
