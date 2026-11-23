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

/** V334 moves what BYOK uses from organization credentials into the BYOK catalog. */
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

    assertThat(head.info().current().getVersion().getVersion()).isEqualTo("335");
    head.validate();
  }

  @Test
  void movesWhatIsInUseIntoTheCatalogOnceAndDropsTheRest() {
    flyway("333").migrate();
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
    // D4: la organización ya tiene GPT_OSS en Groq, así que la credencial del curso B no crea un proveedor de curso.
    assertThat(count("select count(*) from llm.byok_provider where course_cohort_id is not null")).isZero();
    assertThat(count("select count(*) from llm.byok_provider")).isEqualTo(2);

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
    assertThat(jdbc.queryForObject("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ?", UUID.class, COURSE_B)).isEqualTo(existing);
    assertThat(count("select count(*) from llm.course_student_key_model")).isEqualTo(3);
    assertThat(jdbc.queryForMap("select credential_id, deployment_id, model_id, pinned_course_cohort_id,"
        + " had_admin_mark, reason from llm.byok_catalog_only_skipped")).containsEntry("credential_id", longHost)
        .containsEntry("deployment_id", dLong).containsEntry("model_id", "big-model")
        .containsEntry("pinned_course_cohort_id", null).containsEntry("had_admin_mark", true)
        .containsEntry("reason", "UNREADABLE_PROVIDER_ID");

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

  @Test
  void aCourseCredentialWithAModelTheOrganizationDoesNotHaveBecomesACourseProvider() {
    flyway("333").migrate();
    UUID courseCredential = credential("COURSE", COURSE_B, GROQ_URL, "course");
    UUID dCourse = deployment(courseCredential, "openai-compatible", LLAMA);
    policy(COURSE_B, TEACHER);
    pin(COURSE_B, dCourse, 0);

    flyway(null).migrate();

    assertThat(jdbc.queryForMap("select label, base_url, known_id, course_cohort_id, created_by from llm.byok_provider"
        + " where course_cohort_id is not null")).containsEntry("label", "Groq")
        .containsEntry("base_url", GROQ_URL).containsEntry("known_id", "groq")
        .containsEntry("course_cohort_id", COURSE_B).containsEntry("created_by", TEACHER);
    UUID pinned = jdbc.queryForObject("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ?", UUID.class, COURSE_B);
    assertThat(jdbc.queryForObject("select byok_course_cohort_id from llm.model_deployments where id = ?",
        UUID.class, pinned)).isEqualTo(COURSE_B);
  }

  @Test
  void aModelOfAGlobalAndACourseCredentialEndsAsASingleOrganizationModel() {
    flyway("333").migrate();
    UUID global = deployment(credential("GLOBAL", null, GROQ_URL, "g1"), "openai-compatible", LLAMA);
    UUID ofCourse = deployment(credential("COURSE", COURSE_B, GROQ_URL, "course"), "openai-compatible", LLAMA);
    mark(global, null, false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    policy(COURSE_A, ADMIN);
    policy(COURSE_B, TEACHER);
    pin(COURSE_A, global, 0);
    pin(COURSE_B, ofCourse, 0);

    flyway(null).migrate();

    assertThat(count("select count(*) from llm.byok_provider where course_cohort_id is not null")).isZero();
    UUID target = single(jdbc.queryForList("select id from llm.model_deployments where model_id = ?"
        + " and credential_id is null", UUID.class, LLAMA));
    assertThat(jdbc.queryForObject("select byok_course_cohort_id from llm.model_deployments where id = ?",
        UUID.class, target)).isNull();
    assertThat(jdbc.queryForList("select deployment_id from llm.course_student_key_model order by course_cohort_id",
        UUID.class)).containsExactly(target, target);
  }

  @Test
  void aProviderSomeoneTookOutOfTheCatalogIsNotCreatedAgainAndTheSkipIsRecorded() {
    flyway("333").migrate();
    jdbc.update("insert into llm.byok_provider (organization_id, provider, label, base_url, known_id, created_by,"
        + " created_at, removed_at) values (?, 'api-groq-com', 'Groq', ?, 'groq', ?, now(), now())", ORG, GROQ_URL,
        ADMIN);
    UUID credential = credential("GLOBAL", null, GROQ_URL, "g1");
    UUID marked = deployment(credential, "openai-compatible", LLAMA);
    mark(marked, null, false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    policy(COURSE_A, ADMIN);
    pin(COURSE_A, marked, 0);

    flyway(null).migrate();

    assertThat(count("select count(*) from llm.byok_provider where removed_at is null")).isZero();
    assertThat(count("select count(*) from llm.model_deployments where byok_provider_id is not null")).isZero();
    assertThat(count("select count(*) from llm.course_student_key_model")).isZero();
    assertThat(jdbc.queryForMap("select deployment_id, pinned_course_cohort_id, had_admin_mark, reason"
        + " from llm.byok_catalog_only_skipped")).containsEntry("deployment_id", marked)
        .containsEntry("pinned_course_cohort_id", COURSE_A).containsEntry("had_admin_mark", true)
        .containsEntry("reason", "PROVIDER_REMOVED");
  }

  @Test
  void pinPositionsAreRenumberedPerCourseFromZeroKeepingTheOrderAcrossProviders() {
    flyway("333").migrate();
    UUID openaiProvider = UUID.randomUUID();
    jdbc.update("insert into llm.byok_provider (id, organization_id, provider, label, base_url, known_id, created_by,"
        + " created_at) values (?, ?, 'openai', 'OpenAI', 'https://api.openai.com/v1', 'openai', ?, now())",
        openaiProvider, ORG, ADMIN);
    UUID openai = catalogDeployment(openaiProvider, "gpt-5");
    UUID lost = deployment(credential("GLOBAL", null,
        "https://api.a-very-long-host-name-for-the-provider.example.com/v1", "long"), "openai-compatible", "big");
    UUID llama = deployment(credential("GLOBAL", null, GROQ_URL, "g1"), "openai-compatible", LLAMA);
    UUID gpt = deployment(credential("GLOBAL", null, GROQ_URL, "g2"), "openai-compatible", GPT_OSS);
    policy(COURSE_A, ADMIN);
    pin(COURSE_A, lost, 0);
    pin(COURSE_A, llama, 1);
    pin(COURSE_A, openai, 2, "openai");
    pin(COURSE_A, gpt, 3);

    flyway(null).migrate();

    UUID groq = jdbc.queryForObject("select id from llm.byok_provider where provider = 'api-groq-com'", UUID.class);
    assertThat(jdbc.queryForList("select position || ':' || deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ? order by position", String.class, COURSE_A)).containsExactly(
        "0:" + single(catalogDeployments(groq, LLAMA)), "1:" + openai, "2:" + single(catalogDeployments(groq, GPT_OSS)));
  }

  /** Proveedor "api-groq-com" de la organización y otro del curso B, con el modelo en los dos. */
  private static UUID[] organizationAndCourseCopy() {
    UUID ofOrganization = UUID.randomUUID();
    UUID ofCourse = UUID.randomUUID();
    jdbc.update("insert into llm.byok_provider (id, organization_id, provider, label, base_url, known_id, created_by,"
        + " created_at) values (?, ?, 'api-groq-com', 'Groq', ?, 'groq', ?, now())", ofOrganization, ORG, GROQ_URL,
        ADMIN);
    jdbc.update("insert into llm.byok_provider (id, organization_id, course_cohort_id, provider, label, base_url,"
        + " known_id, created_by, created_at) values (?, ?, ?, 'api-groq-com', 'Groq', ?, 'groq', ?, now())",
        ofCourse, ORG, COURSE_B, GROQ_URL, TEACHER);
    UUID own = catalogDeployment(ofOrganization, LLAMA);
    UUID copy = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, provider_key, model_id, model_version, state, capabilities,"
        + " organization_id, byok_provider_id, byok_course_cohort_id) values (?, 'openai-compatible', ?, ?, 'ENABLED',"
        + " '{\"kind\":\"chat\"}'::jsonb, ?, ?, ?)", copy, LLAMA, LLAMA, ORG, ofCourse, COURSE_B);
    mark(copy, null, true, TEACHER, "MODELS", "2026-01-01T00:00:00Z", TEACHER);
    policy(COURSE_B, TEACHER);
    pin(COURSE_B, copy, 0);
    return new UUID[] {own, copy};
  }

  @Test
  void aCourseCopyMovesToAnEligibleOrganizationModelWithoutTouchingItsMark() {
    flyway("333").migrate();
    UUID[] ids = organizationAndCourseCopy();
    UUID own = ids[0];
    UUID copy = ids[1];
    // NOT_VISIBLE_TO_OWNER atiende al Agente de código sin aceptación: el destino es elegible.
    mark(own, "NOT_VISIBLE_TO_OWNER", false, null, "MODELS", "2025-12-01T00:00:00Z", ADMIN);

    flyway(null).migrate();

    assertThat(jdbc.queryForObject("select state from llm.model_deployments where id = ?", String.class, copy))
        .isEqualTo("DISABLED");
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?", copy)).isZero();
    assertThat(jdbc.queryForList("select position || ':' || deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ?", String.class, COURSE_B)).containsExactly("0:" + own);
    assertThat(eligibleForCodeAgent(own)).isTrue();
    // La aceptación del docente no se vuelve institucional: la marca del ADMIN queda como estaba.
    assertThat(jdbc.queryForMap("select accepted_for_assisted_levels, updated_by from llm.byok_enabled_model"
        + " where deployment_id = ?", own)).containsEntry("accepted_for_assisted_levels", false)
        .containsEntry("updated_by", ADMIN);
    assertThat(count("select count(*) from llm.byok_catalog_only_skipped")).isZero();
  }

  @Test
  void aCourseCopyStaysWhenTheEnabledOrganizationModelRetentionIsNotAllowed() {
    flyway("333").migrate();
    UUID[] ids = organizationAndCourseCopy();
    UUID own = ids[0];
    UUID copy = ids[1];
    // Habilitado, pero OWNER_VISIBLE_POSSIBLE sin aceptar: la cadena lo rechaza (retention_not_allowed).
    mark(own, "OWNER_VISIBLE_POSSIBLE", false, null, "MODELS", "2025-12-01T00:00:00Z", ADMIN);

    flyway(null).migrate();

    assertThat(jdbc.queryForObject("select state from llm.model_deployments where id = ?", String.class, copy))
        .isEqualTo("ENABLED");
    UUID pinned = jdbc.queryForObject("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ?", UUID.class, COURSE_B);
    assertThat(pinned).isEqualTo(copy);
    assertThat(eligibleForCodeAgent(pinned)).isTrue();
    assertThat(eligibleForCodeAgent(own)).isFalse();
    assertThat(jdbc.queryForObject("select accepted_for_assisted_levels from llm.byok_enabled_model"
        + " where deployment_id = ?", Boolean.class, own)).isFalse();
    assertThat(jdbc.queryForObject("select reason from llm.byok_catalog_only_skipped where deployment_id = ?",
        String.class, copy)).isEqualTo("KEPT_IN_COURSE");
  }

  @Test
  void marksSavedAtTheSameInstantNeverLeaveAnUnusablePin() {
    // Un mismo guardado deja el mismo updated_at en todas sus marcas. Con retenciones distintas empatadas,
    // la decisión de 2c y la marca que guarda el paso 5 tienen que ser la misma, por los dos caminos:
    // dos credenciales GLOBAL, o una GLOBAL más el modelo que ya estaba en el catálogo.
    flyway("333").migrate();
    String sameInstant = "2026-01-01T00:00:00Z";
    UUID groqProvider = UUID.randomUUID();
    jdbc.update("insert into llm.byok_provider (id, organization_id, provider, label, base_url, known_id, created_by,"
        + " created_at) values (?, ?, 'api-groq-com', 'Groq', ?, 'groq', ?, now())", groqProvider, ORG, GROQ_URL,
        ADMIN);
    UUID globalA = credential("GLOBAL", null, GROQ_URL, "ga");
    UUID globalB = credential("GLOBAL", null, GROQ_URL, "gb");
    UUID ofCourse = credential("COURSE", COURSE_B, GROQ_URL, "course");
    policy(COURSE_B, TEACHER);
    int models = 12;
    for (int i = 0; i < models; i++) {
      String model = "tie-model-" + i;
      String first = i % 4 < 2 ? "OWNER_VISIBLE_POSSIBLE" : "NOT_VISIBLE_TO_OWNER";
      String second = i % 4 < 2 ? "NOT_VISIBLE_TO_OWNER" : "OWNER_VISIBLE_POSSIBLE";
      UUID one = deployment(globalA, "openai-compatible", model);
      mark(one, first, false, null, "MODELS", sameInstant, ADMIN);
      UUID other = i % 2 == 0 ? deployment(globalB, "openai-compatible", model)
          : catalogDeployment(groqProvider, model);
      mark(other, second, false, null, "MODELS", sameInstant, ADMIN);
      UUID courseModel = deployment(ofCourse, "openai-compatible", model);
      mark(courseModel, "OWNER_VISIBLE_POSSIBLE", true, TEACHER, "MODELS", sameInstant, TEACHER);
      pin(COURSE_B, courseModel, i);
    }

    flyway(null).migrate();

    List<UUID> pinned = jdbc.queryForList("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ? order by position", UUID.class, COURSE_B);
    assertThat(pinned).hasSize(models);
    assertThat(pinned).allSatisfy(deployment -> assertThat(eligibleForCodeAgent(deployment))
        .as("fijado %s vigente y elegible para el Agente de código", deployment).isTrue());
    // Y la decisión quedó guardada de forma coherente: cada fijado de organización tiene la retención con
    // la que se decidió promoverlo, y ninguno quedó en una copia de curso desactivada.
    assertThat(count("select count(*) from llm.course_student_key_model p join llm.model_deployments d"
        + " on d.id = p.deployment_id where d.state <> 'ENABLED'")).isZero();
  }

  @Test
  void twoCourseCredentialsOfTheSameModelKeepTheAccessOneOfThemGave() {
    // El curso tiene el modelo por dos credenciales: una deja usar el Agente de código y la otra no. La
    // organización lo tiene sin habilitar para eso. 2c lo deja en el curso; la fusión tiene que conservar
    // la marca que lo hacía utilizable, y 6b no puede mandar el fijado a la organización.
    flyway("333").migrate();
    String sameInstant = "2026-01-01T00:00:00Z";
    UUID global = credential("GLOBAL", null, GROQ_URL, "g");
    UUID courseOne = credential("COURSE", COURSE_B, GROQ_URL, "c1");
    UUID courseTwo = credential("COURSE", COURSE_B, GROQ_URL, "c2");
    policy(COURSE_B, TEACHER);
    int models = 8;
    for (int i = 0; i < models; i++) {
      String model = "two-course-" + i;
      UUID org = deployment(global, "openai-compatible", model);
      mark(org, "OWNER_VISIBLE_POSSIBLE", false, null, "MODELS", sameInstant, ADMIN);
      UUID one = deployment(courseOne, "openai-compatible", model);
      UUID two = deployment(courseTwo, "openai-compatible", model);
      boolean firstUsable = i % 2 == 0;
      mark(one, firstUsable ? "NOT_VISIBLE_TO_OWNER" : "OWNER_VISIBLE_POSSIBLE", false, null, "MODELS",
          sameInstant, TEACHER);
      mark(two, firstUsable ? "OWNER_VISIBLE_POSSIBLE" : "NOT_VISIBLE_TO_OWNER", false, null, "MODELS",
          sameInstant, TEACHER);
      pin(COURSE_B, one, 2 * i);
      pin(COURSE_B, two, 2 * i + 1);
    }

    flyway(null).migrate();

    List<UUID> pinned = jdbc.queryForList("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ? order by position", UUID.class, COURSE_B);
    assertThat(pinned).hasSize(models);
    assertThat(pinned).allSatisfy(deployment -> {
      assertThat(eligibleForCodeAgent(deployment)).as("fijado %s utilizable", deployment).isTrue();
      assertThat(jdbc.queryForObject("select byok_course_cohort_id from llm.model_deployments where id = ?",
          UUID.class, deployment)).isEqualTo(COURSE_B);
    });
    // La marca del curso no pasó a la organización: sus modelos siguen sin poder usarse para el Agente.
    assertThat(jdbc.queryForList("select id from llm.model_deployments where credential_id is null"
        + " and byok_course_cohort_id is null and model_id like 'two-course-%'", UUID.class))
        .hasSize(models).allSatisfy(deployment -> assertThat(eligibleForCodeAgent(deployment)).isFalse());
  }

  @Test
  void aCourseCredentialModelStaysWhenTheGlobalOneWouldNotBeEligible() {
    flyway("333").migrate();
    UUID global = deployment(credential("GLOBAL", null, GROQ_URL, "g1"), "openai-compatible", LLAMA);
    UUID ofCourse = deployment(credential("COURSE", COURSE_B, GROQ_URL, "course"), "openai-compatible", LLAMA);
    mark(global, "OWNER_VISIBLE_POSSIBLE", false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    mark(ofCourse, "OWNER_VISIBLE_POSSIBLE", true, TEACHER, "MODELS", "2026-01-02T00:00:00Z", TEACHER);
    policy(COURSE_B, TEACHER);
    pin(COURSE_B, ofCourse, 0);

    flyway(null).migrate();

    UUID pinned = jdbc.queryForObject("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ?", UUID.class, COURSE_B);
    assertThat(jdbc.queryForObject("select byok_course_cohort_id from llm.model_deployments where id = ?",
        UUID.class, pinned)).isEqualTo(COURSE_B);
    assertThat(eligibleForCodeAgent(pinned)).isTrue();
    UUID orgTarget = jdbc.queryForObject("select id from llm.model_deployments where model_id = ?"
        + " and credential_id is null and byok_course_cohort_id is null", UUID.class, LLAMA);
    assertThat(eligibleForCodeAgent(orgTarget)).isFalse();
    assertThat(jdbc.queryForObject("select reason from llm.byok_catalog_only_skipped where deployment_id = ?",
        String.class, ofCourse)).isEqualTo("KEPT_IN_COURSE");
  }

  @Test
  void aCourseCopyStaysInItsCourseWhenTheOrganizationModelIsNotEnabled() {
    flyway("333").migrate();
    UUID[] ids = organizationAndCourseCopy();
    UUID own = ids[0];
    UUID copy = ids[1];

    flyway(null).migrate();

    // El curso B conserva su modelo habilitado; la organización no lo habilita para otros cursos.
    assertThat(jdbc.queryForObject("select state from llm.model_deployments where id = ?", String.class, copy))
        .isEqualTo("ENABLED");
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?", copy)).isEqualTo(1);
    assertThat(jdbc.queryForList("select deployment_id from llm.course_student_key_model where course_cohort_id = ?",
        UUID.class, COURSE_B)).containsExactly(copy);
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?", own)).isZero();
    assertThat(jdbc.queryForMap("select credential_id, deployment_id, pinned_course_cohort_id, had_admin_mark, reason"
        + " from llm.byok_catalog_only_skipped")).containsEntry("credential_id", null)
        .containsEntry("deployment_id", copy).containsEntry("pinned_course_cohort_id", COURSE_B)
        .containsEntry("had_admin_mark", true).containsEntry("reason", "KEPT_IN_COURSE");
  }

  @Test
  void aMarkedCourseCredentialModelStaysInTheCourseNextToANotEnabledOrganizationOne() {
    flyway("333").migrate();
    UUID global = deployment(credential("GLOBAL", null, GROQ_URL, "g1"), "openai-compatible", LLAMA);
    UUID ofCourse = deployment(credential("COURSE", COURSE_B, GROQ_URL, "course"), "openai-compatible", LLAMA);
    mark(ofCourse, null, true, TEACHER, "MODELS", "2026-01-01T00:00:00Z", TEACHER);
    policy(COURSE_A, ADMIN);
    policy(COURSE_B, TEACHER);
    pin(COURSE_A, global, 0);
    pin(COURSE_B, ofCourse, 0);

    flyway(null).migrate();

    UUID orgTarget = jdbc.queryForObject("select id from llm.model_deployments where model_id = ?"
        + " and credential_id is null and byok_course_cohort_id is null", UUID.class, LLAMA);
    UUID courseTarget = jdbc.queryForObject("select id from llm.model_deployments where model_id = ?"
        + " and credential_id is null and byok_course_cohort_id = ?", UUID.class, LLAMA, COURSE_B);
    assertThat(jdbc.queryForObject("select deployment_id from llm.course_student_key_model where course_cohort_id = ?",
        UUID.class, COURSE_B)).isEqualTo(courseTarget);
    assertThat(jdbc.queryForObject("select deployment_id from llm.course_student_key_model where course_cohort_id = ?",
        UUID.class, COURSE_A)).isEqualTo(orgTarget);
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?", courseTarget)).isEqualTo(1);
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?", orgTarget)).isZero();
    assertThat(jdbc.queryForObject("select reason from llm.byok_catalog_only_skipped where deployment_id = ?",
        String.class, ofCourse)).isEqualTo("KEPT_IN_COURSE");
  }

  @Test
  void anUppercaseSchemeAndHostAreNormalizedBeforeInsertingTheProvider() {
    flyway("333").migrate();
    UUID marked = deployment(credential("GLOBAL", null, "HTTPS://API.GROQ.COM/openai/v1/", "upper"),
        "openai-compatible", LLAMA);
    mark(marked, null, false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);

    flyway(null).migrate();

    assertThat(jdbc.queryForMap("select provider, base_url from llm.byok_provider"))
        .containsEntry("provider", "api-groq-com").containsEntry("base_url", GROQ_URL);
  }

  @Test
  void aDisabledCatalogDeploymentIsNotReusedAsTheTarget() {
    flyway("333").migrate();
    UUID groqProvider = UUID.randomUUID();
    jdbc.update("insert into llm.byok_provider (id, organization_id, provider, label, base_url, known_id, created_by,"
        + " created_at) values (?, ?, 'api-groq-com', 'Groq', ?, 'groq', ?, now())", groqProvider, ORG, GROQ_URL,
        ADMIN);
    UUID disabled = catalogDeployment(groqProvider, LLAMA);
    jdbc.update("update llm.model_deployments set state = 'DISABLED' where id = ?", disabled);
    UUID marked = deployment(credential("GLOBAL", null, GROQ_URL, "g1"), "openai-compatible", LLAMA);
    mark(marked, null, false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    policy(COURSE_A, ADMIN);
    pin(COURSE_A, marked, 0);

    flyway(null).migrate();

    UUID target = jdbc.queryForObject("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ?", UUID.class, COURSE_A);
    assertThat(target).isNotEqualTo(disabled);
    assertThat(jdbc.queryForObject("select state from llm.model_deployments where id = ?", String.class, target))
        .isEqualTo("ENABLED");
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?", target)).isEqualTo(1);
    assertThat(count("select count(*) from llm.byok_enabled_model where deployment_id = ?", disabled)).isZero();
  }

  @Test
  void anOrganizationProviderRemovalDoesNotDropTheCourseOne() {
    flyway("333").migrate();
    jdbc.update("insert into llm.byok_provider (organization_id, provider, label, base_url, known_id, created_by,"
        + " created_at, removed_at) values (?, 'api-groq-com', 'Groq', ?, 'groq', ?, now(), now())", ORG, GROQ_URL,
        ADMIN);
    UUID global = deployment(credential("GLOBAL", null, GROQ_URL, "g1"), "openai-compatible", LLAMA);
    UUID ofCourse = deployment(credential("COURSE", COURSE_B, GROQ_URL, "course"), "openai-compatible", LLAMA);
    mark(global, null, false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    policy(COURSE_B, TEACHER);
    pin(COURSE_B, ofCourse, 0);

    flyway(null).migrate();

    UUID pinned = jdbc.queryForObject("select deployment_id from llm.course_student_key_model"
        + " where course_cohort_id = ?", UUID.class, COURSE_B);
    assertThat(jdbc.queryForObject("select byok_course_cohort_id from llm.model_deployments where id = ?",
        UUID.class, pinned)).isEqualTo(COURSE_B);
    assertThat(count("select count(*) from llm.byok_provider where removed_at is null and course_cohort_id is null"))
        .isZero();
    assertThat(jdbc.queryForObject("select reason from llm.byok_catalog_only_skipped where deployment_id = ?",
        String.class, global)).isEqualTo("PROVIDER_REMOVED");
  }

  @Test
  void aCredentialWithAnotherBaseUrlForTheSameProviderIdIsNotMigrated() {
    flyway("333").migrate();
    UUID groqProvider = UUID.randomUUID();
    jdbc.update("insert into llm.byok_provider (id, organization_id, provider, label, base_url, known_id, created_by,"
        + " created_at) values (?, ?, 'api-groq-com', 'Groq', ?, 'groq', ?, now())", groqProvider, ORG, GROQ_URL,
        ADMIN);
    UUID v2 = deployment(credential("GLOBAL", null, "https://api.groq.com/openai/v2", "v2"), "openai-compatible",
        LLAMA);
    mark(v2, null, false, null, "MODELS", "2026-01-01T00:00:00Z", ADMIN);
    policy(COURSE_A, ADMIN);
    pin(COURSE_A, v2, 0);

    flyway(null).migrate();

    assertThat(catalogDeployments(groqProvider, LLAMA)).isEmpty();
    assertThat(count("select count(*) from llm.course_student_key_model")).isZero();
    assertThat(jdbc.queryForObject("select base_url from llm.byok_provider where id = ?", String.class,
        groqProvider)).isEqualTo(GROQ_URL);
    assertThat(jdbc.queryForMap("select deployment_id, pinned_course_cohort_id, reason"
        + " from llm.byok_catalog_only_skipped")).containsEntry("deployment_id", v2)
        .containsEntry("pinned_course_cohort_id", COURSE_A).containsEntry("reason", "BASE_URL_CONFLICT");
  }

  private static UUID single(List<UUID> ids) {
    assertThat(ids).hasSize(1);
    return ids.get(0);
  }

  private static List<UUID> catalogDeployments(UUID provider, String model) {
    return jdbc.queryForList("select id from llm.model_deployments where byok_provider_id = ? and model_id = ?"
        + " and credential_id is null", UUID.class, provider, model);
  }

  /** Lo que exige la cadena del alumno para el Agente de código (StudentKeyChain): vigente, habilitado y
   * con la retención admitida o aceptada. Una retención sin declarar no se da por admitida acá. */
  private static boolean eligibleForCodeAgent(UUID deployment) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.model_deployments d"
        + " join llm.byok_enabled_model e on e.deployment_id = d.id"
        + " where d.id = ? and d.state = 'ENABLED' and e.code_agent_enabled"
        + " and (e.accepted_for_assisted_levels"
        + " or e.retention_class in ('FORCED_NO_STORE', 'NOT_VISIBLE_TO_OWNER')))", Boolean.class, deployment));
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
    pin(course, deployment, position, "api-groq-com");
  }

  private static void pin(UUID course, UUID deployment, int position, String provider) {
    jdbc.update("insert into llm.course_student_key_model (organization_id, course_cohort_id, provider, model_id,"
        + " deployment_id, position, function) values (?, ?, ?, 'm', ?, ?, 'code_agent')",
        ORG, course, provider, deployment, position);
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
