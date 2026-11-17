package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** M4 (V261) sobre una base V260 con activaciones de V175 y V187: se conservan todas, su organización queda completa,
 * la unicidad pasa a ser entre las habilitadas, el modelo no se puede borrar y el historial no admite cambios. */
class FlywayV261PersonalKeyActivationSoftDeleteTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID ORG_B = UUID.fromString("b0000000-0000-4000-8000-00000000000b");
  private static final String TABLE = "llm.personal_key_course_activation";

  @Test
  void keepsExistingActivationsCompletesTheOrganizationAndSwitchesToPartialIndexes() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "260").migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      UUID registered = UUID.randomUUID();
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
          registered, ORG_B);
      UUID unregistered = UUID.randomUUID();
      UUID owner = UUID.randomUUID();
      UUID deployment = deployment(jdbc, owner);
      activate(jdbc, owner, registered, "tutor", deployment, true);
      activate(jdbc, owner, registered, "generator", deployment, true);
      activate(jdbc, owner, registered, "evaluator", deployment, false);
      jdbc.update("insert into " + TABLE + " (owner_user_id, course_cohort_id, function, model_deployment_id,"
          + " organization_id) values (?, ?, 'tutor', ?, ?)", owner, unregistered, deployment, ORG_B);
      // Una fila vieja sin organización (el trigger de V223 solo mira los INSERT y los cambios de la columna).
      jdbc.execute("alter table " + TABLE + " disable trigger zz_require_organization_id");
      jdbc.update("update " + TABLE + " set organization_id = null where course_cohort_id = ?", unregistered);
      jdbc.execute("alter table " + TABLE + " enable trigger zz_require_organization_id");
      int before = count(jdbc);

      flyway(postgres, null).migrate();

      assertThat(count(jdbc)).as("no se pierde ninguna activación").isEqualTo(before);
      assertThat(jdbc.queryForList("select organization_id from " + TABLE + " where course_cohort_id = ?",
          UUID.class, unregistered)).containsExactly(DEFAULT_ORG);
      assertThat(jdbc.queryForList("select distinct organization_id from " + TABLE + " where course_cohort_id = ?",
          UUID.class, registered)).containsExactly(ORG_B);
      assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where organization_id is null",
          Integer.class)).isZero();
      assertThat(jdbc.queryForObject("select is_nullable from information_schema.columns where table_schema='llm'"
          + " and table_name='personal_key_course_activation' and column_name='organization_id'", String.class))
          .isEqualTo("NO");
      assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where enabled", Integer.class)).isEqualTo(3);
      assertThat(jdbc.queryForObject("select deactivated_at is not null from " + TABLE + " where function='evaluator'",
          Boolean.class)).as("la que V259 apagó queda con su marca de baja").isTrue();
      assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where enabled and deactivated_at is not null",
          Integer.class)).isZero();

      partialIndexes(jdbc, registered);
      embeddingAndCaps(jdbc, registered, deployment, owner);
      deploymentIsRestricted(jdbc, deployment);
      eventsAreAppendOnly(jdbc, registered, owner);
    }
  }

  private static void partialIndexes(JdbcTemplate jdbc, UUID course) {
    List<String> names = jdbc.queryForList("select indexdef from pg_indexes where schemaname='llm'"
        + " and tablename='personal_key_course_activation' and indexname like '%one_%'", String.class);
    // Nueve de V261 más el del agente de código (V278), también parcial.
    assertThat(names).hasSize(10).allSatisfy(def -> assertThat(def).contains("WHERE").contains("enabled"));
    UUID other = UUID.randomUUID();
    UUID otherDeployment = deployment(jdbc, other);
    assertRejected(jdbc, "dos tutores habilitados", () -> activate(jdbc, other, course, "tutor", otherDeployment, true));
    activate(jdbc, other, course, "tutor", otherDeployment, false);
    activate(jdbc, other, course, "tutor", otherDeployment, false);
    assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where course_cohort_id = ? and function='tutor'",
        Integer.class, course)).as("las desactivadas se acumulan").isEqualTo(3);
    assertRejected(jdbc, "dos generadores habilitados del mismo dueño y curso",
        () -> activate(jdbc, jdbc.queryForObject("select owner_user_id from " + TABLE
            + " where function='generator' and enabled", UUID.class), course, "generator", otherDeployment, true));
  }

  private static void embeddingAndCaps(JdbcTemplate jdbc, UUID course, UUID deployment, UUID owner) {
    activate(jdbc, owner, course, "embedding", deployment, true);
    assertRejected(jdbc, "dos embeddings habilitados", () -> activate(jdbc, UUID.randomUUID(), course, "embedding",
        deployment, true));
    assertRejected(jdbc, "uso inválido", () -> activate(jdbc, owner, course, "social_moderation", deployment, true));
    jdbc.update("update " + TABLE + " set student_cap_usd = 5, student_cap_period = 'WEEK', terms_version = 'v1',"
        + " terms_accepted_at = now() where function = 'embedding'");
    assertRejected(jdbc, "período inválido", () -> jdbc.update("update " + TABLE
        + " set student_cap_period = 'YEAR' where function = 'embedding'"));
    assertRejected(jdbc, "tope sin período", () -> jdbc.update("update " + TABLE
        + " set student_cap_usd = 1, student_cap_period = null where function = 'embedding'"));
  }

  private static void deploymentIsRestricted(JdbcTemplate jdbc, UUID deployment) {
    assertRejected(jdbc, "el modelo con activaciones no se borra en cascada",
        () -> jdbc.update("delete from llm.model_deployments where id = ?", deployment));
  }

  private static void eventsAreAppendOnly(JdbcTemplate jdbc, UUID course, UUID owner) {
    for (String type : List.of("ACTIVATED", "REPLACED", "DEACTIVATED", "AUTO_DEACTIVATED", "CAP_CHANGED")) {
      event(jdbc, type, course, owner);
    }
    assertRejected(jdbc, "tipo inválido", () -> event(jdbc, "DELETED", course, owner));
    assertRejected(jdbc, "UPDATE del historial",
        () -> jdbc.update("update llm.personal_key_activation_events set reason = 'x'"));
    assertRejected(jdbc, "DELETE del historial", () -> jdbc.update("delete from llm.personal_key_activation_events"));
  }

  private static void event(JdbcTemplate jdbc, String type, UUID course, UUID owner) {
    jdbc.update("insert into llm.personal_key_activation_events (event_type, organization_id, course_cohort_id,"
        + " function, owner_user_id, actor_user_id, reason) values (?, ?, ?, 'tutor', ?, ?, 'motivo')",
        type, ORG_B, course, owner, owner);
  }

  private static void assertRejected(JdbcTemplate jdbc, String why, Runnable action) {
    assertThatThrownBy(action::run).as(why).isInstanceOf(DataAccessException.class);
  }

  private static int count(JdbcTemplate jdbc) {
    return jdbc.queryForObject("select count(*) from " + TABLE, Integer.class);
  }

  private static UUID deployment(JdbcTemplate jdbc, UUID owner) {
    UUID credential = jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id, organization_id) values ('fake', ?, ?, ?, 'x',"
            + " ?, 'USER', ?, ?) returning id",
        UUID.class, "k" + UUID.randomUUID(), new byte[] {0}, new byte[] {0}, owner, owner, ORG_B);
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities) values (?, ?, 'fake', '1', ?, '1', '{}'::jsonb)",
        deployment, credential, "m" + deployment);
    return deployment;
  }

  private static void activate(JdbcTemplate jdbc, UUID owner, UUID course, String function, UUID deployment,
      boolean enabled) {
    jdbc.update("insert into " + TABLE + " (owner_user_id, course_cohort_id, function, model_deployment_id,"
        + " enabled) values (?, ?, ?, ?, ?)", owner, course, function, deployment, enabled);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", DEFAULT_ORG.toString()));
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }
}
