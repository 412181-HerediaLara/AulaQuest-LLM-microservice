package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** LLM-EP09-H03 (#3948): reindexado de fragmentos sin vector o con el de otro modelo, por lotes,
 * reanudable y sin que dos transacciones tomen el mismo lote, contra Postgres + pgvector reales. */
class RagReindexIT extends AbstractIntegrationIT {
  private static final String ACTIVE = "fake:fake-embedding";

  @Autowired RagReindexService reindex;
  @Autowired RagReindexStore store;
  @Autowired RagDocumentRepository documents;
  @Autowired PgVectorStoreAdapter vectorStore;
  @Autowired PlatformTransactionManager transactions;

  private final UUID cohort = UUID.randomUUID();

  /** El modelo de embeddings sale de la organización del curso (PR 2). */
  @org.junit.jupiter.api.BeforeEach
  void ownTheCourse() {
    ownCourse(cohort);
  }

  private final List<UUID> created = new ArrayList<>();

  /** La cola es global y la base es compartida entre ITs: se vacía antes de cada caso para que solo
   * queden los fragmentos que siembra el propio test. */
  @BeforeEach
  void drainLeftoversOfOtherTests() {
    reindexAll();
  }

  /** El reindexado mira todas las cohortes: cada test limpia lo suyo para no tocar a los demás. */
  @AfterEach
  void cleanUp() {
    created.forEach(id -> jdbc.update("delete from llm.rag_documents where id = ?", id));
  }

  private UUID documentWith(boolean active, String... contents) {
    UUID documentId = UUID.randomUUID();
    created.add(documentId);
    documents.save(
        new RagDocument(
            new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("apunte.pdf", 10, 1, contents.length, "p"),
            new RagDocument.Lifecycle(active)),
        "pdf".getBytes());
    List<DocumentChunk> chunks = new ArrayList<>();
    for (int i = 0; i < contents.length; i++) {
      chunks.add(DocumentChunk.nuevo(cohort, documentId, "apunte.pdf", i + 1, i, contents[i]));
    }
    vectorStore.indexChunks(documentId, chunks, null);
    return documentId;
  }

  private void setVector(UUID documentId, int chunkIndex, String model) {
    float[] vector = new float[768];
    vector[chunkIndex] = 1f;
    jdbc.update(
        "update llm.rag_chunks set embedding = ?, embedding_model = ? where document_id = ? and"
            + " chunk_index = ?",
        new com.pgvector.PGvector(vector), model, documentId, chunkIndex);
  }

  private List<String> models(UUID documentId) {
    return jdbc.queryForList(
        "select embedding_model from llm.rag_chunks where document_id = ? order by chunk_index",
        String.class,
        documentId);
  }

  private int reindexAll() {
    int total = 0;
    for (int updated = reindex.reindexNextBatch(); updated > 0; updated = reindex.reindexNextBatch()) {
      total += updated;
    }
    return total;
  }

  @Test
  void completesPendingChunksAndReembedsTheOnesOfAnotherModel() {
    UUID doc = documentWith(true, "pendiente", "modelo viejo", "ya vigente");
    setVector(doc, 1, "onnx-local:otro-modelo");
    setVector(doc, 2, ACTIVE);

    assertThat(store.pendingByDocument(List.of(doc))).containsEntry(doc, 2);
    assertThat(reindexAll()).isEqualTo(2);

    assertThat(models(doc)).containsOnly(ACTIVE);
    assertThat(store.pendingByDocument(List.of(doc))).doesNotContainKey(doc);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.rag_chunks where document_id = ? and embedding is null",
                Integer.class,
                doc))
        .isZero();
  }

  @Test
  void aRetiredDocumentIsNeverReindexed() {
    UUID retired = documentWith(false, "material retirado");

    reindexAll();

    assertThat(models(retired)).containsOnlyNulls();
  }

  @Test
  void twoConcurrentTransactionsNeverTakeTheSameChunks() throws Exception {
    UUID doc = documentWith(true, "a", "b", "c", "d", "e", "f");
    TransactionTemplate tx = new TransactionTemplate(transactions);
    CountDownLatch firstClaimed = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Set<UUID> first = new HashSet<>();
    Thread holder =
        new Thread(
            () ->
                tx.executeWithoutResult(
                    status -> {
                      store.claimBatch(3).forEach(chunk -> first.add(chunk.id()));
                      firstClaimed.countDown();
                      try {
                        release.await(10, TimeUnit.SECONDS);
                      } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                      }
                    }));
    holder.start();
    assertThat(firstClaimed.await(10, TimeUnit.SECONDS)).isTrue();

    Set<UUID> second = new HashSet<>();
    tx.executeWithoutResult(status -> store.claimBatch(10).forEach(c -> second.add(c.id())));
    release.countDown();
    holder.join();

    assertThat(first).hasSize(3);
    assertThat(second).hasSize(3).doesNotContainAnyElementsOf(first);
    assertThat(store.pendingByDocument(List.of(doc))).containsEntry(doc, 6);
  }

  @Test
  void aBatchThatRollsBackStaysPendingAndIsResumedLater() {
    UUID doc = documentWith(true, "uno", "dos");
    TransactionTemplate tx = new TransactionTemplate(transactions);

    tx.executeWithoutResult(
        status -> {
          assertThat(store.claimBatch(10)).hasSize(2);
          status.setRollbackOnly(); // el proceso "se cae" antes del commit
        });

    assertThat(store.pendingByDocument(List.of(doc))).containsEntry(doc, 2);
    assertThat(reindexAll()).isEqualTo(2);
    assertThat(models(doc)).containsOnly(ACTIVE);
  }

  @Test
  void theDocumentListShowsHowManyChunksArePending() throws Exception {
    UUID doc = documentWith(true, "uno", "dos", "tres");
    setVector(doc, 0, ACTIVE);

    var list =
        body(
            mvc.perform(
                    TutorRagIT.cohortTeacher(
                            TutorRagIT.practice(get("/api/llm/rag/documents")), cohort)
                        .param("course_cohort_id", cohort.toString()))
                .andExpect(status().isOk()));

    assertThat(list).hasSize(1);
    assertThat(list.get(0).path("id").asText()).isEqualTo(doc.toString());
    assertThat(list.get(0).path("chunk_count").asInt()).isEqualTo(3);
    assertThat(list.get(0).path("pending_reindex_chunks").asInt()).isEqualTo(2);
  }

  @Test
  void aBlankChunkNeverEntersTheQueueSoItCannotStallTheReindex() {
    UUID doc = documentWith(true, "   ", "contenido real");

    assertThat(store.pendingByDocument(List.of(doc))).containsEntry(doc, 1);
    reindexAll();
    assertThat(models(doc)).containsExactly(null, ACTIVE);
  }

  @Test
  void aChunkTheProviderCouldNotVectorizeStaysPending() {
    UUID doc = documentWith(true, "contenido");
    // EmbeddingResult sin vector: no se guarda ni cambia el modelo.
    store.update(List.of());
    assertThat(store.pendingByDocument(List.of(doc))).containsEntry(doc, 1);
    assertThat(new EmbeddingResult(new float[0], "fake", "fake-embedding").modelKey())
        .isEqualTo(ACTIVE);
  }
}
