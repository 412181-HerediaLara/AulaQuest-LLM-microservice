package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgLexicalIndexAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SectionAvailabilityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * LLM-EP09-H10 (T1/T2/T5/T7): el índice léxico de V142 sobre Postgres real. Comprueba que la columna
 * generada {@code content_tsv} existe, que la búsqueda FTS nativa devuelve resultados ordenados con
 * el score normalizado, que trae el {@code section_title} y que el aislamiento por cohorte no cruza
 * documentos de otra cohorte. Usa el adaptador real con JDBC, sin contexto Spring.
 */
@DisplayName("RAG · LLM-EP09-H10 — índice léxico FTS sobre rag_chunks")
class RagLexicalIndexIT {

  @Test
  void indexesLexicalArtifactsAndIsolatesByCohort() throws Exception {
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

      UUID cohortA = UUID.randomUUID();
      UUID cohortB = UUID.randomUUID();
      UUID docA = UUID.randomUUID();
      UUID docB = UUID.randomUUID();

      try (Connection connection = connect(postgres)) {
        seedDocument(connection, docA, cohortA, "arquitectura.pdf", true);
        seedDocument(connection, docB, cohortB, "otra.pdf", true);
        seedChunk(connection, docA, "arquitectura.pdf", 1, 0,
            "El despliegue continuo y la arquitectura de microservicios son clave.",
            "Arquitectura");
        seedChunk(connection, docB, "otra.pdf", 1, 0,
            "El despliegue continuo y la arquitectura de microservicios son clave.",
            "Otra cohorte");

        try (var statement = connection.createStatement();
            var rows =
                statement.executeQuery(
                    "select count(*) from llm.rag_chunks where content_tsv is not null")) {
          assertThat(rows.next()).isTrue();
          assertThat(rows.getInt(1)).isEqualTo(2);
        }
      }

      JdbcTemplate jdbc =
          new JdbcTemplate(
              new DriverManagerDataSource(
                  postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(jdbc, SectionAvailabilityFilter.disabled());

      List<DocumentChunk> hits =
          adapter.searchTopK(cohortA, List.of(docA), "microservicios", 5);

      assertThat(hits).hasSize(1);
      DocumentChunk hit = hits.get(0);
      assertThat(hit.documentId()).isEqualTo(docA);
      assertThat(hit.courseCohortId()).isEqualTo(cohortA);
      assertThat(hit.sectionTitle()).isEqualTo("Arquitectura");
      assertThat(hit.contentText()).contains("microservicios");
      assertThat(hit.similarityScore()).isBetween(0.0, 1.0).isGreaterThan(0.0);

      // Aunque la otra cohorte tiene el mismo término, nunca aparece.
      assertThat(hits).noneMatch(chunk -> chunk.documentId().equals(docB));

      assertThat(adapter.searchTopK(cohortA, List.of(docA), "termino-inexistente-zzz", 5)).isEmpty();

      assertThat(adapter.getChunks(docA))
          .singleElement()
          .satisfies(chunk -> assertThat(chunk.sectionTitle()).isEqualTo("Arquitectura"));
    }
  }

  @Test
  void inactiveDocumentIsNotSearchableByTheLexicalIndex() throws Exception {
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

      UUID cohort = UUID.randomUUID();
      UUID inactiveDoc = UUID.randomUUID();

      try (Connection connection = connect(postgres)) {
        // T7: material retirado/inactivo (active = false) no debe ser consultable.
        seedDocument(connection, inactiveDoc, cohort, "retirado.pdf", false);
        seedChunk(connection, inactiveDoc, "retirado.pdf", 1, 0,
            "Contenido sobre microservicios y despliegue continuo.", "Sección");
      }

      JdbcTemplate jdbc =
          new JdbcTemplate(
              new DriverManagerDataSource(
                  postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(jdbc, SectionAvailabilityFilter.disabled());

      // El fragmento existe físicamente, pero el aislamiento por documento activo
      // lo deja fuera de la búsqueda léxica.
      assertThat(adapter.getChunks(inactiveDoc)).hasSize(1);
      assertThat(adapter.searchTopK(cohort, List.of(inactiveDoc), "microservicios", 5)).isEmpty();
    }
  }

  @Test
  void aStrongLexicalMatchScoresAboveHalf() throws Exception {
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

      UUID cohort = UUID.randomUUID();
      UUID document = UUID.randomUUID();
      // Match denso: el término de la consulta aparece muchas veces, así el rank
      // crudo de ts_rank_cd supera 1. Con doble normalización el score quedaría
      // por debajo de 0,5 y este caso fallaría.
      String dense = "microservicios ".repeat(40);

      try (Connection connection = connect(postgres)) {
        seedDocument(connection, document, cohort, "denso.pdf", true);
        seedChunk(connection, document, "denso.pdf", 1, 0, dense, "Microservicios");
      }

      JdbcTemplate jdbc =
          new JdbcTemplate(
              new DriverManagerDataSource(
                  postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      PgLexicalIndexAdapter adapter = new PgLexicalIndexAdapter(jdbc, SectionAvailabilityFilter.disabled());

      List<DocumentChunk> hits =
          adapter.searchTopK(cohort, List.of(document), "microservicios", 5);

      assertThat(hits).hasSize(1);
      assertThat(hits.get(0).similarityScore()).isGreaterThan(0.5).isLessThanOrEqualTo(1.0);
    }
  }

  private static Connection connect(PostgreSQLContainer<?> postgres) throws Exception {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

  private static void seedDocument(
      Connection connection, UUID id, UUID cohort, String fileName, boolean active)
      throws Exception {
    try (PreparedStatement owner = connection.prepareStatement(
        "insert into llm.course_organizations (course_id, organization_id)"
            + " values (?, 'a0000000-0000-4000-8000-000000000001') on conflict do nothing")) {
      owner.setObject(1, cohort);
      owner.executeUpdate();
    }
    try (PreparedStatement statement =
        connection.prepareStatement(
            "insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes,"
                + " page_count, chunk_count, active) values (?, ?, ?, 1, 1, 1, ?)")) {
      statement.setObject(1, id);
      statement.setObject(2, cohort);
      statement.setString(3, fileName);
      statement.setBoolean(4, active);
      statement.executeUpdate();
    }
  }

  private static void seedChunk(
      Connection connection,
      UUID documentId,
      String documentName,
      int pageNumber,
      int chunkIndex,
      String content,
      String sectionTitle)
      throws Exception {
    try (PreparedStatement statement =
        connection.prepareStatement(
            "insert into llm.rag_chunks (document_id, document_name, page_number, chunk_index,"
                + " content, section_title) values (?, ?, ?, ?, ?, ?)")) {
      statement.setObject(1, documentId);
      statement.setString(2, documentName);
      statement.setInt(3, pageNumber);
      statement.setInt(4, chunkIndex);
      statement.setString(5, content);
      statement.setString(6, sectionTitle);
      statement.executeUpdate();
    }
  }
}
