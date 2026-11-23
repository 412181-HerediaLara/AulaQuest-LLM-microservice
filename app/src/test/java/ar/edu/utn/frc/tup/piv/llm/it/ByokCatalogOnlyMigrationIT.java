package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** V330 moves what BYOK uses from organization credentials into the BYOK catalog. */
class ByokCatalogOnlyMigrationIT {

  private static final UUID ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID COURSE_A = UUID.fromString("c0000000-0000-4000-8000-00000000000a");
  private static final UUID COURSE_B = UUID.fromString("c0000000-0000-4000-8000-00000000000b");
  private static final UUID ADMIN = UUID.fromString("d0000000-0000-4000-8000-000000000001");
  private static final UUID TEACHER = UUID.fromString("d0000000-0000-4000-8000-000000000002");
  private static final String GROQ_URL = "https://api.groq.com/openai/v1";
  private static final String GPT_OSS = "openai/gpt-oss-120b";
  private static final String LLAMA = "llama-3.3-70b";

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
  void migratesAnEmptyDatabase() {
    Flyway head = flyway(null);
    head.migrate();

    assertThat(head.info().current().getVersion().getVersion()).isEqualTo("330");
    head.validate();
  }

  @Test
  void movesWhatIsInUseIntoTheCatalogOnceAndDropsTheRest() {
    flyway("329").migrate();
    UUID g1 = credential("GLOBAL", null, GROQ_URL + "/", "g1");
    UUID g2 = credential("GLOBAL", null, GROQ_URL, "g2");
    UUID g3 = credential("GLOBAL", null, GROQ_URL, "g3");
    UUID g4 = credential("GLOBAL", null, GROQ_URL, "g4");
    UUID g5 = credential("GLOBAL", null, GROQ_URL, "g5");
    UUID courseCredential = credential("COURSE", COURSE_B, GROQ_URL, "course");
    UUID gemini = credential("GLOBAL", null, null, "gemini");
    UUID longHost = credential("GLOBAL", null, "https://api.a-very-long-host-name-for-the-provider.example.com/v1",
        "long");
    UUID d1 = deployment(g1, "openai-compatible", GPT_OSS);
    UUID d2 = deployment(g2, "openai-compatible", GPT_OSS);
    UUID d3 = deployment(g3, "openai-compatible", GPT_OSS);
    UUID d4 = deployment(g4, "openai-compatible", "qwen/qwen3.8-27b");
    UUID d5 = deployment(g5, "openai-compatible", LLAMA);
    UUID dCourse = deployment(courseCredential, "openai-compatible", GPT_OSS);
    UUID dGemini = deployment(gemini, "gemini", "gemini-2.5-flash");
    UUID dLong = deployment(longHost, "openai-compatible", "big-model");
    UUID groqProvider = UUID.randomUUID();
    jdbc.update("insert into llm.byok_provider (id, organization_id, provider, label, base_url, known_id, created_by,"
        + " created_at) values (?, ?, 'api-groq-com', 'Groq', ?, 'groq', ?, now())", groqProvider, ORG, GROQ_URL, ADMIN);
    UUID existing = catalogDeployment(groqProvider, GPT_OSS);
    mark(existing, "OWNER_VISIBLE_POSSIBLE", false, null, "MODELS", "2025-12-01T00:00:00Z", ADMIN);
    mark(d1, "UNKNOWN", false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    mark(d2, null, true, TEACHER, "CHAT_1_TOKEN", "2026-02-01T00:00:00Z", ADMIN);
    mark(dGemini, null, false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    mark(dLong, null, false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    policy(COURSE_A, ADMIN);
    policy(COURSE_B, TEACHER);
    pin(COURSE_A, d3, 0);
    pin(COURSE_A, d1, 1);
    pin(COURSE_A, d5, 2);
    pin(COURSE_B, dCourse, 0);
    List<Map<String, Object>> credentialsBefore = jdbc.queryForList("select id, state, scope::text, public_configuration::text from llm.provider_credentials order by id");
    int credentialDeploymentsBefore = count("select count(*) from llm.model_deployments where credential_id is not null");

    flyway(null).migrate();

    assertThat(count("select count(*) from llm.byok_provider where organization_id = ? and course_cohort_id is null"
        + " and provider = 'api-groq-com'", ORG)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select id from llm.byok_provider where provider = 'api-groq-com'"
        + " and course_cohort_id is null", UUID.class)).isEqualTo(groqProvider);
    assertThat(jdbc.queryForMap("select label, base_url, known_id, created_by from llm.byok_provider"
        + " where provider = 'gemini'")).containsEntry("label", "Google Gemini")
        .containsEntry("base_url", "https://generativelanguage.googleapis.com").containsEntry("known_id", "gemini")
        .containsEntry("created_by", new UUID(0, 0));
    assertThat(jdbc.queryForMap("select label, base_url, known_id, course_cohort_id from llm.byok_provider"
        + " where course_cohort_id is not null")).containsEntry("label", "Groq")
        .containsEntry("base_url", GROQ_URL).containsEntry("known_id", "groq")
        .containsEntry("course_cohort_id", COURSE_B);
    assertThat(count("select count(*) from llm.byok_provider")).isEqualTo(3);

    assertThat(catalogDeployments(groqProvider, GPT_OSS)).containsExactly(existing);
    UUID llama = single(catalogDeployments(groqProvider, LLAMA));
    assertThat(catalogDeployments(groqProvider, "qwen/qwen3.8-27b")).isEmpty();
    assertThat(count("select count(*) from llm.model_deployments where byok_provider_id is not null"
        + " and byok_course_cohort_id is null and provider_key = 'openai-compatible'")).isEqualTo(2);

    assertThat(jdbc.queryForMap("select tutor_enabled, code_agent_enabled, accepted_for_assisted_levels, accepted_by,"
        + " retention_class, probe_mode from llm.byok_enabled_model where deployment_id = ?", existing))
        .containsEntry("tutor_enabled", false).containsEntry("code_agent_enabled", true)
        .containsEntry("accepted_for_assisted_levels", true).containsEntry("accepted_by", TEACHER)
        .containsEntry("retention_class", "OWNER_VISIBLE_POSSIBLE").containsEntry("probe_mode", "CHAT_1_TOKEN");
    assertThat(count("select count(*) from llm.byok_enabled_model")).isEqualTo(2);
    UUID geminiCatalog = jdbc.queryForObject("select d.id from llm.model_deployments d join llm.byok_provider b"
        + " on b.id = d.byok_provider_id where b.provider = 'gemini' and d.credential_id is null", UUID.class);
    assertThat(jdbc.queryForObject("select provider_key from llm.model_deployments where id = ?", String.class,
        geminiCatalog)).isEqualTo("gemini");
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?", geminiCatalog)).isEqualTo(1);

    assertThat(jdbc.queryForList("select position || ':' || deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ? order by position", String.class, COURSE_A))
        .containsExactly("0:" + existing, "1:" + llama);
    UUID courseCatalog = jdbc.queryForObject("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ?", UUID.class, COURSE_B);
    assertThat(jdbc.queryForObject("select byok_course_cohort_id from llm.model_deployments where id = ?",
        UUID.class, courseCatalog)).isEqualTo(COURSE_B);
    assertThat(count("select count(*) from llm.course_student_key_model")).isEqualTo(3);

    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id in"
        + " (select id from llm.model_deployments where credential_id is not null)")).isZero();
    assertThat(count("select count(*) from llm.course_student_key_model where deployment_id in"
        + " (select id from llm.model_deployments where credential_id is not null)")).isZero();
    assertThat(count("select count(*) from llm.byok_provider where provider like 'api-a-very%'")).isZero();
    assertThat(jdbc.queryForList("select id, state, scope::text, public_configuration::text from llm.provider_credentials order by id"))
        .isEqualTo(credentialsBefore);
    assertThat(count("select count(*) from llm.model_deployments where credential_id is not null"))
        .isEqualTo(credentialDeploymentsBefore).isEqualTo(8);
    assertThat(List.of(d1, d2, d3, d4, d5, dCourse, dGemini, dLong)).allSatisfy(id ->
        assertThat(count("select count(*) from llm.model_deployments where id = ?", id)).isEqualTo(1));
  }

  private static UUID single(List<UUID> ids) {
    assertThat(ids).hasSize(1);
    return ids.get(0);
  }

  private static List<UUID> catalogDeployments(UUID provider, String model) {
    return jdbc.queryForList("select id from llm.model_deployments where byok_provider_id = ? and model_id = ?"
        + " and credential_id is null", UUID.class, provider, model);
  }

  private static int count(String sql, Object... args) {
    return jdbc.queryForObject(sql, Integer.class, args);
  }

  private static UUID credential(String scope, UUID course, String baseUrl, String name) {
    String configuration = baseUrl == null ? "{}" : "{\"baseUrl\":\"" + baseUrl + "\"}";
    return jdbc.queryForObject("insert into llm.provider_credentials (provider_key, display_name, public_configuration,"
        + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version, course_cohort_id,"
        + " organization_id) values ('openai-compatible', ?, ?::jsonb, 'x', ?, 'ACTIVE',"
        + " cast(? as llm.provider_credential_scope), 'VAULT', ?, 1, ?, ?) returning id",
        UUID.class, name, configuration, ADMIN, scope, "tpi/it/" + name, course, ORG);
  }

  private static UUID deployment(UUID credential, String providerKey, String model) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, ?, '1', ?, 'v1', '{}'::jsonb, 'CANDIDATE')",
        id, credential, providerKey, model);
    return id;
  }

  private static UUID catalogDeployment(UUID provider, String model) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, provider_key, model_id, model_version, state, capabilities,"
        + " organization_id, byok_provider_id) values (?, 'openai-compatible', ?, ?, 'ENABLED',"
        + " '{\"kind\":\"chat\"}'::jsonb, ?, ?)", id, model, model, ORG, provider);
    return id;
  }

  private static void mark(UUID deployment, String retention, boolean accepted, UUID acceptedBy, String probe,
      String at, UUID updatedBy) {
    jdbc.update("insert into llm.byok_enabled_model (organization_id, deployment_id, tutor_enabled, code_agent_enabled,"
        + " updated_by, updated_at, retention_class, accepted_for_assisted_levels, accepted_by, accepted_at,"
        + " probe_mode) values (?, ?, false, true, ?, cast(? as timestamptz), ?, ?, ?,"
        + " case when ? then cast(? as timestamptz) end, ?)",
        ORG, deployment, updatedBy, at, retention, accepted, acceptedBy, accepted, at, probe);
  }

  private static void policy(UUID course, UUID updatedBy) {
    jdbc.update("insert into llm.course_student_key_policy (organization_id, course_cohort_id, practice_mode,"
        + " assessment_mode, updated_by, updated_at) values (?, ?, 'STUDENT_ONLY', 'SYSTEM_ONLY', ?, now())",
        ORG, course, updatedBy);
  }

  private static void pin(UUID course, UUID deployment, int position) {
    jdbc.update("insert into llm.course_student_key_model (organization_id, course_cohort_id, provider, model_id,"
        + " deployment_id, position, function) values (?, ?, 'api-groq-com', 'm', ?, ?, 'code_agent')",
        ORG, course, deployment, position);
  }

  private static Flyway flyway(String target) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", ORG.toString()));
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }
}
