package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorSchema;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagHealthIndicator;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagMigrationLocationCustomizer;
import java.sql.DriverManager;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * Una base que se migró sin pgvector (V28 en su variante sin la parte vectorial, como queda en el
 * mesh con {@code postgres:16-alpine}) y después pasa a tener la extensión: al arrancar, sin cambios
 * de código ni {@code flyway repair}, el servicio completa el esquema vectorial y RAG funciona de
 * punta a punta (ingesta con embeddings y búsqueda vectorial).
 */
@Import(RagPgvectorUpgradeIT.UpgradeDataSource.class)
class RagPgvectorUpgradeIT extends AbstractIntegrationIT {

  private static final String DATABASE = "llm_upgrade";
  private static final String UPGRADE_URL;

  static {
    try (var admin =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var statement = admin.createStatement()) {
      statement.execute("create database " + DATABASE);
    } catch (java.sql.SQLException error) {
      throw new IllegalStateException("No se pudo crear la base de upgrade", error);
    }
    UPGRADE_URL = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + DATABASE);
    // Estado previo: migrada sin pgvector (misma cadena que corre en el mesh).
    Flyway.configure()
        .dataSource(UPGRADE_URL, POSTGRES.getUsername(), POSTGRES.getPassword())
        .schemas("llm")
        .defaultSchema("llm")
        .createSchemas(true)
        .locations("classpath:db/migration", RagMigrationLocationCustomizer.WITHOUT_PGVECTOR)
        .load()
        .migrate();
  }

  /** Datasource propio contra la base de upgrade (ver {@code RagWithoutPgvectorIT}). */
  @TestConfiguration
  static class UpgradeDataSource {
    @Bean
    DataSource dataSource() {
      return DataSourceBuilder.create()
          .url(UPGRADE_URL)
          .username(POSTGRES.getUsername())
          .password(POSTGRES.getPassword())
          .build();
    }
  }

  @Autowired RagCapabilityPort rag;
  @Autowired RagHealthIndicator ragHealth;

  @Test
  @DisplayName(
      "Dada una base migrada sin pgvector que ahora tiene la extensión, cuando el servicio arranca,"
          + " entonces completa el esquema vectorial y la ingesta y la búsqueda vectorial funcionan")
  void ragWorksAfterPgvectorBecomesAvailable() throws Exception {
    assertThat(jdbc.queryForObject("select current_database()", String.class)).isEqualTo(DATABASE);
    assertThat(
            jdbc.queryForObject(
                "select description from llm.flyway_schema_history where version = '28'",
                String.class))
        .isEqualTo(PgVectorSchema.V28_WITHOUT_PGVECTOR_DESCRIPTION);
    assertThat(
            jdbc.queryForObject(
                "select udt_name from information_schema.columns where table_schema = 'llm' and"
                    + " table_name = 'rag_chunks' and column_name = 'embedding'",
                String.class))
        .isEqualTo("vector");
    assertThat(rag.enabled()).isTrue();
    assertThat(ragHealth.health().getDetails()).containsEntry("enabled", true);

    UUID cohort = UUID.randomUUID();
    var document =
        body(
            mvc.perform(
                    TutorRagIT.cohortTeacher(
                            TutorRagIT.practice(post("/api/llm/rag/documents/sample")), cohort)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .param("courseCohortId", cohort.toString()))
                .andExpect(status().isCreated()));
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.rag_chunks where embedding is not null", Integer.class))
        .isPositive();

    var answer =
        body(
            mvc.perform(
                    TutorRagIT.cohortTeacher(
                            TutorRagIT.practiceAs(UUID.randomUUID(), post("/api/llm/rag/chat")),
                            cohort)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .content(
                            "{\"courseCohortId\":\""
                                + cohort
                                + "\",\"learnerId\":\""
                                + UUID.randomUUID()
                                + "\",\"documentIds\":[\""
                                + document.path("id").asText()
                                + "\"],\"pregunta\":\"¿De qué trata el documento?\"}"))
                .andExpect(status().isOk()));
    assertThat(answer.path("estado").asText()).isEqualTo("OK");
    assertThat(answer.path("fuentes")).isNotEmpty();
  }
}
