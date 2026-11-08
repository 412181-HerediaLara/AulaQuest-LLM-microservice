package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * AC-10: Verifica que en el reindexado los fragmentos sin vector de una cohorte
 * excluida (sin IA) no sean reclamados por claimBatch, mientras que los de otra
 * cohorte con IA sí sean reclamados.
 */
@DisplayName("RagReindexStore — Exclusión de cohortes sin IA en claimBatch")
class RagReindexStoreExclusionIT extends AbstractIntegrationIT {

  @Autowired
  private RagReindexStore store;

  @Autowired
  private RagDocumentRepository documents;

  @Autowired
  private PgVectorStoreAdapter vectorStore;

  @Autowired
  private TransactionTemplate transactions;

  private final List<UUID> createdDocuments = new ArrayList<>();
  private UUID cohortWithoutAi;
  private UUID cohortWithAi;

  @BeforeEach
  void setUp() {
    cohortWithoutAi = UUID.randomUUID(); ownCourse(cohortWithoutAi);
    cohortWithAi = UUID.randomUUID(); ownCourse(cohortWithAi);
  }

  @AfterEach
  void cleanUp() {
    createdDocuments.forEach(docId -> jdbc.update("delete from llm.rag_documents where id = ?", docId));
    createdDocuments.clear();
  }

  private UUID createDocumentWithPendingChunks(UUID cohortId, String... chunkContents) {
    UUID documentId = UUID.randomUUID();
    createdDocuments.add(documentId);
    documents.save(
        new RagDocument(
            new RagDocument.Identity(documentId, cohortId, OffsetDateTime.now()),
            new RagDocument.Metadata("doc-" + documentId + ".pdf", 100, 1, chunkContents.length, "pdf"),
            new RagDocument.Lifecycle(true)),
        "dummy-pdf".getBytes());

    List<DocumentChunk> chunks = new ArrayList<>();
    for (int i = 0; i < chunkContents.length; i++) {
      chunks.add(DocumentChunk.nuevo(
          cohortId,
          documentId,
          "doc-" + documentId + ".pdf",
          i + 1,
          i,
          chunkContents[i]));
    }
    // indexChunks with null embeddings leaves chunks with embedding = null (NEEDS_REINDEX)
    vectorStore.indexChunks(documentId, chunks, null);
    return documentId;
  }

  @Test
  void claimBatchExcludesChunksBelongingToExcludedCohorts() {
    UUID docExcluded = createDocumentWithPendingChunks(cohortWithoutAi, "Chunk 1 sin IA", "Chunk 2 sin IA");
    UUID docIncluded = createDocumentWithPendingChunks(cohortWithAi, "Chunk 1 con IA", "Chunk 2 con IA");

    List<RagReindexStore.PendingChunk> claimed = transactions.execute(
        status -> store.claimBatch(10, Set.of(cohortWithoutAi)));

    assertThat(claimed).isNotEmpty();
    List<UUID> claimedCohortIds = claimed.stream()
        .map(RagReindexStore.PendingChunk::courseCohortId)
        .toList();

    // No chunk from the excluded cohort should be claimed
    assertThat(claimedCohortIds).doesNotContain(cohortWithoutAi);

    // Chunks from the non-excluded cohort should be claimed
    assertThat(claimedCohortIds).contains(cohortWithAi);
  }

  @Test
  void claimBatchWithoutExcludedCohortsClaimsChunksFromAllCohorts() {
    createDocumentWithPendingChunks(cohortWithoutAi, "Chunk sin IA");
    createDocumentWithPendingChunks(cohortWithAi, "Chunk con IA");

    List<RagReindexStore.PendingChunk> claimed = transactions.execute(
        status -> store.claimBatch(10, Collections.emptySet()));

    assertThat(claimed).isNotEmpty();
    List<UUID> claimedCohortIds = claimed.stream()
        .map(RagReindexStore.PendingChunk::courseCohortId)
        .toList();

    assertThat(claimedCohortIds).contains(cohortWithoutAi, cohortWithAi);
  }

  @Test
  void claimBatchWithNullExcludedCohortsDelegatesToAllCohorts() {
    createDocumentWithPendingChunks(cohortWithoutAi, "Chunk solo");

    List<RagReindexStore.PendingChunk> claimed = transactions.execute(
        status -> store.claimBatch(10, null));

    assertThat(claimed).isNotEmpty();
    List<UUID> claimedCohortIds = claimed.stream()
        .map(RagReindexStore.PendingChunk::courseCohortId)
        .toList();

    assertThat(claimedCohortIds).contains(cohortWithoutAi);
  }
}
