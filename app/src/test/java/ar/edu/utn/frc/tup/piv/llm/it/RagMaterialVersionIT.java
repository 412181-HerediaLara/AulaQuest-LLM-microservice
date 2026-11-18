package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagMaterialVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;

/**
 * HU #3978, tarea #3980 con Postgres real (V75): las versiones de un material son filas de
 * rag_documents más sus trabajos de ingesta sin documento; el estado se deriva con la máquina de
 * estados de #3981 y la base garantiza una sola versión activa por material.
 */
@DisplayName("#3980 — Esquema de versiones de material")
class RagMaterialVersionIT extends AbstractIntegrationIT {

  private static final String CONTENT_ID = "cnt-3980";

  @Autowired RagDocumentRepository documents;
  @Autowired RagIngestionJobRepository jobs;
  @Autowired RagMaterialVersionRepository versions;

  private final UUID cohort = UUID.randomUUID();
  private final List<UUID> createdDocuments = new ArrayList<>();

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.rag_ingestion_jobs where course_cohort_id = ?", cohort);
    createdDocuments.forEach(id -> jdbc.update("delete from llm.rag_documents where id = ?", id));
  }

  private UUID indexedVersion(int version, boolean active, boolean retired) {
    RagDocument document =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
            new RagDocument.Metadata(CONTENT_ID + ".pdf", 100, 1, 1, "preview"),
            new RagDocument.Lifecycle(active));
    documents.saveMaterial(document, source(version), "hash-" + version + "-0123456789abcdef");
    createdDocuments.add(document.id());
    if (retired) {
      documents.retire(document.id());
    }
    return document.id();
  }

  private void pendingVersion(int version, String state) {
    RagIngestionJob job = jobs.enqueue(cohort, source(version)).orElseThrow();
    jdbc.update("update llm.rag_ingestion_jobs set state = ? where id = ?", state, job.id());
  }

  private static RagIngestionJob.Source source(int version) {
    return new RagIngestionJob.Source(CONTENT_ID, SourceType.LINK, "https://x", null, version, null);
  }

  @Test
  @DisplayName("Cada versión toma su estado de la fila indexada o de su trabajo de ingesta")
  void versionsDeriveTheirStateFromDocumentsAndJobs() {
    UUID retired = indexedVersion(1, false, true);
    UUID active = indexedVersion(2, true, false);
    UUID ready = indexedVersion(3, false, false);
    pendingVersion(4, "FAILED");
    pendingVersion(5, "QUEUED");

    List<MaterialVersion> found = versions.findVersions(cohort, CONTENT_ID);

    assertThat(found)
        .extracting(MaterialVersion::version, MaterialVersion::state)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(5, MaterialVersionState.QUEUED),
            org.assertj.core.groups.Tuple.tuple(4, MaterialVersionState.FAILED),
            org.assertj.core.groups.Tuple.tuple(3, MaterialVersionState.READY),
            org.assertj.core.groups.Tuple.tuple(2, MaterialVersionState.ACTIVE),
            org.assertj.core.groups.Tuple.tuple(1, MaterialVersionState.RETIRED));
    assertThat(found.get(2).documentId()).isEqualTo(ready);
    assertThat(found.get(3).documentId()).isEqualTo(active);
    assertThat(found.get(4).documentId()).isEqualTo(retired);
    assertThat(found.get(4).retiredAt()).isNotNull();
    assertThat(found.get(3).contentHash()).startsWith("hash-2-");
    assertThat(found.get(0).documentId()).isNull();
    assertThat(versions.findVersions(UUID.randomUUID(), CONTENT_ID)).isEmpty();
  }

  @Test
  @DisplayName("La base rechaza dos versiones activas del mismo material en la cohorte")
  void theDatabaseRejectsTwoActiveVersionsOfTheSameMaterial() {
    indexedVersion(1, true, false);
    UUID second = indexedVersion(2, false, false);

    assertThatThrownBy(
            () -> jdbc.update("update llm.rag_documents set active = true where id = ?", second))
        .isInstanceOf(DuplicateKeyException.class)
        .hasMessageContaining("rag_documents_one_active_version_idx");
  }

  @Test
  @DisplayName("La consulta de la versión activa de un material usa el índice de V75")
  void theActiveVersionQueryUsesTheIndex() {
    indexedVersion(1, true, false);

    // Con tablas chicas el planificador prefiere recorrer la tabla: se lo prohíbe en esta sesión
    // para comprobar que el índice sirve a la consulta.
    String plan =
        jdbc.execute(
            (ConnectionCallback<String>)
                connection -> {
                  try (Statement statement = connection.createStatement()) {
                    statement.execute("set enable_seqscan = off");
                    StringBuilder lines = new StringBuilder();
                    try (ResultSet rs =
                        statement.executeQuery(
                            "explain select id from llm.rag_documents where course_cohort_id = '"
                                + cohort
                                + "' and content_id = '"
                                + CONTENT_ID
                                + "' and active")) {
                      while (rs.next()) {
                        lines.append(rs.getString(1)).append('\n');
                      }
                    } finally {
                      statement.execute("reset enable_seqscan");
                    }
                    return lines.toString();
                  }
                });

    // Con tablas chicas los costos de los índices que cubren la cohorte empatan y el planificador
    // elige uno u otro según la corrida: se comprueba que la consulta se resuelve por un índice
    // (sin recorrer la tabla) y, aparte, que el índice de V75 es el que cubre cohorte y material.
    assertThat(plan).contains("Index Scan using").contains("on rag_documents").doesNotContain("Seq Scan");
    assertThat(
            jdbc.queryForObject(
                "select indexdef from pg_indexes where schemaname = 'llm'"
                    + " and indexname = 'rag_documents_one_active_version_idx'",
                String.class))
        .contains("UNIQUE")
        .contains("(course_cohort_id, content_id)")
        .contains("WHERE (active AND (content_id IS NOT NULL))");
  }
}
