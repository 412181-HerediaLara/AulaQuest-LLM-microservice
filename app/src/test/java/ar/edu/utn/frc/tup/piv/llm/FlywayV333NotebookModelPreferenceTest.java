package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookModelPreference;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** V333 guarda qué modelo eligió cada alumno para su key en el cuaderno de cada
 * curso; al borrar el despliegue la elección se va con él. */
class FlywayV333NotebookModelPreferenceTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");

  @Test
  void theChoiceIsUpsertedScopedAndDeletedWithTheDeployment() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      var flyway = Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true)
          .placeholders(Map.of("existing_data_organization_id", DEFAULT_ORG.toString()));
      flyway.target("332").load().migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      UUID first = deployment(jdbc, "llama-a");
      UUID second = deployment(jdbc, "llama-b");
      flyway.target("latest").load().migrate();

      var preferences = new JdbcNotebookModelPreference(jdbc);
      UUID org = UUID.randomUUID();
      UUID course = UUID.randomUUID();
      UUID student = UUID.randomUUID();
      assertThat(preferences.find(org, course, student)).isEmpty();
      preferences.save(org, course, student, first);
      preferences.save(org, course, student, first);
      assertThat(preferences.find(org, course, student)).contains(first);
      preferences.save(org, course, student, second);
      assertThat(preferences.find(org, course, student)).contains(second);
      // Otra organización u otro curso no ven la elección.
      assertThat(preferences.find(UUID.randomUUID(), course, student)).isEmpty();
      assertThat(preferences.find(org, UUID.randomUUID(), student)).isEmpty();
      assertThat(jdbc.queryForObject("select count(*) from llm.notebook_model_preference", Integer.class))
          .isEqualTo(1);
      // Un despliegue que no existe no se puede elegir.
      assertThatThrownBy(() -> preferences.save(org, course, UUID.randomUUID(), UUID.randomUUID()))
          .isInstanceOf(DataAccessException.class);

      jdbc.update("delete from llm.model_deployments where id = ?", second);
      assertThat(preferences.find(org, course, student)).isEmpty();

      preferences.save(org, course, student, first);
      preferences.delete(org, course, student);
      preferences.delete(org, course, student);
      assertThat(preferences.find(org, course, student)).isEmpty();
    }
  }

  private static UUID deployment(JdbcTemplate jdbc, String model) {
    UUID credential = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
        + " secret_mask, created_by_user_id, state, scope, secret_source, secret_ref, secret_version,"
        + " course_cohort_id, organization_id) values (?, 'openai-compatible', ?, '{}'::jsonb, 'x', ?, 'ACTIVE',"
        + " 'GLOBAL'::llm.provider_credential_scope, 'VAULT', ?, 1, null, ?)",
        credential, "Sistema " + credential, UUID.randomUUID(), "tpi/it/" + credential, DEFAULT_ORG);
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
        + " model_version, capabilities, evaluator_state) values (?, ?, 'openai-compatible', '1', ?, 'v1',"
        + " '{}'::jsonb, 'CANDIDATE')", deployment, credential, model);
    return deployment;
  }
}
