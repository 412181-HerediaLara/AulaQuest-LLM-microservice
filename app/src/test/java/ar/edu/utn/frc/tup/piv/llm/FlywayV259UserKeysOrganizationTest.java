package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** M1 (V259) over a populated V220 database: each personal key gets the organization of its
 * activations, a key activated in two organizations stays in the most recent one and the other
 * activation is switched off (the row stays), and a key without activations is left for the job. */
class FlywayV259UserKeysOrganizationTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID ORG_A = UUID.fromString("a0000000-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("b0000000-0000-4000-8000-00000000000b");

  @Test
  void assignsTheOrganizationOfExistingPersonalKeysAndSwitchesOffTheOtherOnes() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "220").migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      UUID courseA1 = course(jdbc, ORG_A);
      UUID courseA2 = course(jdbc, ORG_A);
      UUID courseB = course(jdbc, ORG_B);
      UUID unregistered = UUID.randomUUID();

      UUID oneOrg = userKey(jdbc, null);
      activate(jdbc, oneOrg, courseA1, "tutor", "2026-10-01T00:00:00Z");
      activate(jdbc, oneOrg, courseA2, "tutor", "2026-10-02T00:00:00Z");

      UUID twoOrgs = userKey(jdbc, null);
      activate(jdbc, twoOrgs, courseA2, "generator", "2026-10-03T00:00:00Z");
      activate(jdbc, twoOrgs, courseB, "generator", "2026-10-09T00:00:00Z");

      UUID withoutActivations = userKey(jdbc, null);

      UUID onlyDisabled = userKey(jdbc, null);
      activate(jdbc, onlyDisabled, course(jdbc, ORG_A), "tutor", "2026-10-05T00:00:00Z");
      jdbc.update("update llm.personal_key_course_activation set enabled=false where model_deployment_id in"
          + " (select id from llm.model_deployments where credential_id=?)", onlyDisabled);

      UUID inDefault = userKey(jdbc, null);
      activate(jdbc, inDefault, unregistered, "tutor", "2026-10-06T00:00:00Z");

      UUID alreadyOwned = userKey(jdbc, ORG_A);
      activate(jdbc, alreadyOwned, courseB, "tutor", "2026-10-07T00:00:00Z");

      UUID global = jdbc.queryForObject(
          "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
              + " secret_mask, created_by_user_id, scope, organization_id) values ('fake', 'G', ?, ?, 'x', ?,"
              + " 'GLOBAL', ?) returning id", UUID.class, new byte[] {0}, new byte[] {0}, UUID.randomUUID(), ORG_B);
      int activationsBefore = jdbc.queryForObject(
          "select count(*) from llm.personal_key_course_activation", Integer.class);

      flyway(postgres, "259").migrate();

      assertThat(organizationOf(jdbc, oneOrg)).isEqualTo(ORG_A);
      assertThat(enabledActivations(jdbc, oneOrg)).isEqualTo(2);
      assertThat(organizationOf(jdbc, twoOrgs)).isEqualTo(ORG_B);
      assertThat(enabledCourses(jdbc, twoOrgs)).containsExactly(courseB);
      assertThat(totalActivations(jdbc, twoOrgs)).isEqualTo(2);
      assertThat(organizationOf(jdbc, withoutActivations)).isNull();
      assertThat(organizationOf(jdbc, onlyDisabled)).isNull();
      assertThat(organizationOf(jdbc, inDefault)).isEqualTo(DEFAULT_ORG);
      assertThat(organizationOf(jdbc, alreadyOwned)).isEqualTo(ORG_A);
      assertThat(enabledActivations(jdbc, alreadyOwned)).isZero();
      assertThat(totalActivations(jdbc, alreadyOwned)).isEqualTo(1);
      assertThat(organizationOf(jdbc, global)).isEqualTo(ORG_B);
      assertThat(jdbc.queryForObject("select count(*) from llm.personal_key_course_activation", Integer.class))
          .isEqualTo(activationsBefore);
    }
  }

  private static UUID course(JdbcTemplate jdbc, UUID organization) {
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        course, organization);
    return course;
  }

  private static UUID userKey(JdbcTemplate jdbc, UUID organization) {
    return jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, owner_user_id, organization_id) values ('fake', ?, ?, ?, 'x',"
            + " ?, 'USER', ?, ?) returning id",
        UUID.class, "k" + UUID.randomUUID(), new byte[] {0}, new byte[] {0}, UUID.randomUUID(), UUID.randomUUID(),
        organization);
  }

  private static void activate(JdbcTemplate jdbc, UUID credential, UUID course, String function, String updatedAt) {
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities) values (?, ?, 'fake', '1', ?, '1', '{}'::jsonb)",
        deployment, credential, "m" + deployment);
    jdbc.update("insert into llm.personal_key_course_activation (owner_user_id, course_cohort_id, function,"
        + " model_deployment_id, updated_at) select owner_user_id, ?, ?, ?, ?::timestamptz"
        + " from llm.provider_credentials where id = ?", course, function, deployment, updatedAt, credential);
  }

  private static UUID organizationOf(JdbcTemplate jdbc, UUID credential) {
    return jdbc.queryForObject("select organization_id from llm.provider_credentials where id = ?",
        UUID.class, credential);
  }

  private static int enabledActivations(JdbcTemplate jdbc, UUID credential) {
    return enabledCourses(jdbc, credential).size();
  }

  private static java.util.List<UUID> enabledCourses(JdbcTemplate jdbc, UUID credential) {
    return jdbc.queryForList("select a.course_cohort_id from llm.personal_key_course_activation a"
        + " join llm.model_deployments d on d.id = a.model_deployment_id where d.credential_id = ? and a.enabled",
        UUID.class, credential);
  }

  private static int totalActivations(JdbcTemplate jdbc, UUID credential) {
    return jdbc.queryForObject("select count(*) from llm.personal_key_course_activation a"
        + " join llm.model_deployments d on d.id = a.model_deployment_id where d.credential_id = ?",
        Integer.class, credential);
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
