package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * #3999 · V142 con Postgres real y Flyway programático: sin el contexto Spring, para observar la
 * migración pura y no el estado que además baja el seed de laboratorio ({@code -1}). Una base nueva
 * arranca con la política calibrada {@code 0.818 / 8 / 2} y sin editor, y la migración no pisa una
 * fila que un ADMIN ya editó.
 */
@DisplayName("RAG · #3999 — Default calibrado de la política de respaldo (V142)")
class RagSupportPolicyDefaultMigrationIT {

  private static final double CALIBRATED_MIN_SCORE = 0.818;
  private static final int CALIBRATED_TOP_K = 8;
  private static final int CALIBRATED_MIN_CHUNKS = 2;
  private static final String MIGRATION =
      "db/migration/V142__rag_support_policy_calibrated_defaults.sql";

  @Test
  void aFreshBaseStartsWithTheCalibratedPolicyAndTheMigrationNeverOverwritesAnAdminEdit()
      throws Exception {
    try (PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm")
          .defaultSchema("llm")
          .createSchemas(true)
          .load()
          .migrate();
      JdbcTemplate jdbc =
          new JdbcTemplate(
              new DriverManagerDataSource(
                  postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));

      // Caso feliz: base nueva, nadie editó la fila todavía.
      assertThat(minScore(jdbc)).as("min_score calibrado").isEqualTo(CALIBRATED_MIN_SCORE);
      assertThat(topK(jdbc)).as("top_k del default").isEqualTo(CALIBRATED_TOP_K);
      assertThat(minChunks(jdbc)).as("min_chunks calibrado").isEqualTo(CALIBRATED_MIN_CHUNKS);
      assertThat(updatedBy(jdbc)).as("la fila sigue sin editor").isNull();

      // Guarda anti-pisado: un ADMIN ya la editó; el SQL real de la migración no debe cambiarla.
      UUID actor = UUID.randomUUID();
      jdbc.update(
          "update llm.rag_support_settings set min_score = 0.5, top_k = 4, min_chunks = 1,"
              + " updated_by_user_id = ? where id = 1",
          actor);
      jdbc.execute(new ClassPathResource(MIGRATION).getContentAsString(StandardCharsets.UTF_8));

      assertThat(minScore(jdbc)).as("la migración no pisa la fila editada").isEqualTo(0.5);
      assertThat(topK(jdbc)).as("top_k editado intacto").isEqualTo(4);
      assertThat(minChunks(jdbc)).as("min_chunks editado intacto").isEqualTo(1);
      assertThat(updatedBy(jdbc)).as("el editor se preserva").isEqualTo(actor);

      // La política calibrada respeta las invariantes del dominio (el constructor no lanza y
      // min_chunks queda dentro de [1, top_k]).
      SupportPolicy calibrated =
          new SupportPolicy(CALIBRATED_MIN_SCORE, CALIBRATED_TOP_K, CALIBRATED_MIN_CHUNKS);
      assertThat(calibrated.minChunks()).isBetween(1, calibrated.topK());
    }
  }

  private static Double minScore(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select min_score from llm.rag_support_settings where id = 1", Double.class);
  }

  private static Integer topK(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select top_k from llm.rag_support_settings where id = 1", Integer.class);
  }

  private static Integer minChunks(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select min_chunks from llm.rag_support_settings where id = 1", Integer.class);
  }

  private static UUID updatedBy(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select updated_by_user_id from llm.rag_support_settings where id = 1", UUID.class);
  }
}
