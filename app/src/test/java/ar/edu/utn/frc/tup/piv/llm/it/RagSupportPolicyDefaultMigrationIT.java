package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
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
 * #3999 · V145 con Postgres real y Flyway programático: sin contexto Spring,
 * para observar la migración pura y no el estado que además baja el seed de
 * laboratorio ({@code -1}). Una base nueva arranca en {@code 0.818 / 8 / 2} y
 * sin editor; no pisa una fila con editor ni toca {@code updated_at}.
 */
@DisplayName("RAG · #3999 — Default calibrado de la política de respaldo (V145)")
class RagSupportPolicyDefaultMigrationIT {

  private static final double CALIBRATED_MIN_SCORE = 0.818;
  private static final int CALIBRATED_TOP_K = 8;
  private static final int CALIBRATED_MIN_CHUNKS = 2;
  private static final String MIGRATION =
      "db/migration/V145__rag_support_policy_calibrated_defaults.sql";

  @Test
  void aFreshBaseStartsWithTheCalibratedPolicyAndTheMigrationNeverOverwritesAnAdminEdit()
      throws Exception {
    try (PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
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

      String migration =
          new ClassPathResource(MIGRATION).getContentAsString(StandardCharsets.UTF_8)
              // V222 reemplazó la clave id = 1 por la organización: se reejecuta la misma guarda sobre ella.
              .replace("WHERE id = 1", "WHERE organization_id = 'a0000000-0000-4000-8000-000000000001'");

      // Caso feliz: base nueva, nadie editó la fila todavía.
      assertThat(minScore(jdbc)).as("min_score calibrado").isEqualTo(CALIBRATED_MIN_SCORE);
      assertThat(topK(jdbc)).as("top_k del default").isEqualTo(CALIBRATED_TOP_K);
      assertThat(minChunks(jdbc)).as("min_chunks calibrado").isEqualTo(CALIBRATED_MIN_CHUNKS);
      assertThat(updatedBy(jdbc)).as("la fila sigue sin editor").isNull();

      // No toca updated_at: re-ejecutar el SQL sobre la fila sin editor no lo mueve.
      OffsetDateTime updatedAt = updatedAt(jdbc);
      jdbc.execute(migration);
      assertThat(updatedAt(jdbc)).as("updated_at intacto").isEqualTo(updatedAt);

      // Guarda anti-pisado: un ADMIN ya la editó; el SQL real de la migración no debe cambiarla.
      UUID actor = UUID.randomUUID();
      jdbc.update(
          "update llm.rag_support_settings set min_score = 0.5, top_k = 4, min_chunks = 1,"
              + " updated_by_user_id = ? where organization_id = 'a0000000-0000-4000-8000-000000000001'",
          actor);
      jdbc.execute(migration);

      assertThat(minScore(jdbc)).as("la migración no pisa la fila editada").isEqualTo(0.5);
      assertThat(topK(jdbc)).as("top_k editado intacto").isEqualTo(4);
      assertThat(minChunks(jdbc)).as("min_chunks editado intacto").isEqualTo(1);
      assertThat(updatedBy(jdbc)).as("el editor se preserva").isEqualTo(actor);

      // La guarda depende del editor, no del valor: con los mismos valores del default
      // pero un editor, la migración tampoco la pisa.
      UUID secondActor = UUID.randomUUID();
      jdbc.update(
          "update llm.rag_support_settings set min_score = ?, top_k = ?, min_chunks = ?,"
              + " updated_by_user_id = ? where organization_id = 'a0000000-0000-4000-8000-000000000001'",
          CALIBRATED_MIN_SCORE,
          CALIBRATED_TOP_K,
          CALIBRATED_MIN_CHUNKS,
          secondActor);
      jdbc.execute(migration);

      assertThat(minScore(jdbc)).as("defaults con editor intactos").isEqualTo(CALIBRATED_MIN_SCORE);
      assertThat(minChunks(jdbc)).as("min_chunks con editor intacto").isEqualTo(CALIBRATED_MIN_CHUNKS);
      assertThat(updatedBy(jdbc)).as("el segundo editor se preserva").isEqualTo(secondActor);

      // La política calibrada respeta las invariantes del dominio (el constructor no lanza y
      // min_chunks queda dentro de [1, top_k]).
      SupportPolicy calibrated =
          new SupportPolicy(CALIBRATED_MIN_SCORE, CALIBRATED_TOP_K, CALIBRATED_MIN_CHUNKS);
      assertThat(calibrated.minChunks()).isBetween(1, calibrated.topK());
    }
  }

  private static OffsetDateTime updatedAt(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select updated_at from llm.rag_support_settings where organization_id = 'a0000000-0000-4000-8000-000000000001'", OffsetDateTime.class);
  }

  private static Double minScore(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select min_score from llm.rag_support_settings where organization_id = 'a0000000-0000-4000-8000-000000000001'", Double.class);
  }

  private static Integer topK(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select top_k from llm.rag_support_settings where organization_id = 'a0000000-0000-4000-8000-000000000001'", Integer.class);
  }

  private static Integer minChunks(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select min_chunks from llm.rag_support_settings where organization_id = 'a0000000-0000-4000-8000-000000000001'", Integer.class);
  }

  private static UUID updatedBy(JdbcTemplate jdbc) {
    return jdbc.queryForObject(
        "select updated_by_user_id from llm.rag_support_settings where organization_id = 'a0000000-0000-4000-8000-000000000001'", UUID.class);
  }
}
