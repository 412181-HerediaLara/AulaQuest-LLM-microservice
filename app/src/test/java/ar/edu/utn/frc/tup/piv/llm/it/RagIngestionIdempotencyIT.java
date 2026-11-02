package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** HU #3964, tarea #7608 con Postgres real: reprocesar el mismo material
 * (materialId + version + SHA-256) no genera fragmentos ni versiones nuevas,
 * tampoco cuando dos procesos del mismo material corren a la vez. */
@DisplayName("RAG · #7608 — Ingesta idempotente por material, versión y hash")
class RagIngestionIdempotencyIT extends AbstractIntegrationIT {

  private static final String TEXT =
      "Apunte de árboles AVL: rotaciones simples y dobles, factor de balanceo y altura,"
          + " con el detalle suficiente para superar el umbral de calidad de la ingesta.";

  @Autowired RagMaterialIndexer indexer;
  @Autowired RagIngestionJobRepository jobQueue;
  @Autowired OrganizationScopeContext organizations;

  private final UUID cohort = UUID.randomUUID();
  private final String materialId = UUID.randomUUID().toString();

  /** Sin dueño registrado el encolado se descarta: el curso del test pertenece a la organización de test. */
  @BeforeEach
  void ownTheCohort() {
    ownCourse(cohort);
  }

  /** Encola un trabajo del material. El anterior del mismo material pasa a FAILED para que el encolado no lo
   * descarte como duplicado: así se simula una reentrega o un huérfano
   * recuperado mientras el original sigue en curso. */
  private RagIngestionJob enqueuedJob(int version) {
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'FAILED' where course_cohort_id = ?"
            + " and content_id = ? and state in ('QUEUED', 'RUNNING')",
        cohort,
        materialId);
    RagIngestionJob queued = jobQueue
        .enqueue(
            cohort,
            new RagIngestionJob.Source(materialId, SourceType.LINK, "https://x", null, version, null))
        .orElseThrow();
    return jobQueue.findById(queued.id()).orElseThrow();
  }

  private void markRunning(RagIngestionJob... jobs) {
    for (RagIngestionJob job : jobs) {
      jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());
    }
  }

  private RagDocument ingest(RagIngestionJob job, String text) {
    markRunning(job);
    return indexer.ingestText(job, List.of(new ExtractedPage(1, text))).document();
  }

  private int documents() {
    return jdbc.queryForObject(
        "select count(*) from llm.rag_documents where course_cohort_id = ? and content_id = ?",
        Integer.class,
        cohort,
        materialId);
  }

  private List<String> chunkRows() {
    return jdbc.queryForList(
        "select c.id::text from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id"
            + " where d.course_cohort_id = ? and d.content_id = ? order by c.id",
        String.class,
        cohort,
        materialId);
  }

  private int chunkCount(UUID documentId) {
    return jdbc.queryForObject(
        "select chunk_count from llm.rag_documents where id = ?", Integer.class, documentId);
  }

  @Test
  @DisplayName("Procesar dos veces el mismo material deja el mismo chunk_count y las mismas filas")
  void processingTheSameMaterialTwiceChangesNothing() {
    RagDocument first = ingest(enqueuedJob(1), TEXT);
    List<String> rowsAfterFirst = chunkRows();
    int countAfterFirst = chunkCount(first.id());

    RagDocument second = ingest(enqueuedJob(1), TEXT);

    assertThat(second.id()).isEqualTo(first.id());
    assertThat(documents()).isEqualTo(1);
    assertThat(chunkCount(first.id())).isEqualTo(countAfterFirst);
    assertThat(chunkRows()).isNotEmpty().isEqualTo(rowsAfterFirst);
  }

  @Test
  @DisplayName("Dos procesos simultáneos de la misma versión escriben una sola vez")
  void twoConcurrentRunsOfTheSameVersionWriteOnce() throws Exception {
    // Con una versión activa previa, la nueva entra pasiva: no la frena el índice
    // de una sola activa (V75) y, sin el candado, quedaban dos copias de la v2.
    ingest(enqueuedJob(1), TEXT);
    RagIngestionJob first = enqueuedJob(2);
    RagIngestionJob second = enqueuedJob(2);
    markRunning(first, second);
    String v2 = TEXT + " Segunda versión con ejercicios resueltos de rotaciones.";
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    List<Future<RagDocument>> results = new ArrayList<>();
    try {
      for (RagIngestionJob job : List.of(first, second)) {
        results.add(
            pool.submit(
                () -> {
                  start.await(5, TimeUnit.SECONDS);
                  // Cada hilo de worker fija su organización, como el worker real.
                  try (var ignored = organizations.bindOrganization(TestOrganization.ID)) {
                    return indexer.ingestText(job, List.of(new ExtractedPage(1, v2))).document();
                  }
                }));
      }
      start.countDown();
      RagDocument a = results.get(0).get(30, TimeUnit.SECONDS);
      RagDocument b = results.get(1).get(30, TimeUnit.SECONDS);

      assertThat(a.id()).isEqualTo(b.id());
    } finally {
      pool.shutdownNow();
    }

    assertThat(documents()).isEqualTo(2);
    List<String> rows = chunkRows();
    RagDocument again = ingest(enqueuedJob(2), v2);
    assertThat(again.id()).isEqualTo(results.get(0).get().id());
    assertThat(chunkRows()).isEqualTo(rows);
  }
}
