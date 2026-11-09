package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore.EmbeddedChunk;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore.PendingChunk;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Claims de V182 contra PostgreSQL, sin sustituirlos por locks en memoria. */
class RagReindexFencingIT extends AbstractIntegrationIT {
  @Autowired private RagReindexStore store;
  private final List<UUID> documents = new ArrayList<>();

  @AfterEach
  void cleanDocuments() {
    documents.forEach(id -> jdbc.update("delete from llm.rag_documents where id = ?", id));
  }

  @Test
  void aCommittedClaimExcludesOtherWorkersWithoutHoldingATransaction() {
    UUID chunk = chunk();
    PendingChunk first = claim(chunk);
    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    assertThat(store.claimBatch(1000)).noneMatch(row -> row.id().equals(chunk));
    assertThat(first.claimToken()).isNotNull();
    store.release(List.of(first));
    assertThat(claim(chunk).claimToken()).isNotEqualTo(first.claimToken());
  }

  @Test
  void anExpiredWorkerCannotOverwriteOrReleaseTheNewOwnersResult() {
    UUID chunk = chunk();
    PendingChunk old = claim(chunk);
    jdbc.update("update llm.rag_chunks set reindex_claim_until = clock_timestamp() - interval '1 second' where id = ?", chunk);
    PendingChunk current = claim(chunk);
    assertThat(store.renew(List.of(old), Duration.ofMinutes(1))).isFalse();
    assertThat(store.update(List.of(vector(old)))).isZero();
    store.release(List.of(old));
    assertThat(store.renew(List.of(current), Duration.ofMinutes(1))).isTrue();
    assertThat(store.update(List.of(vector(current)))).isEqualTo(1);
  }

  @Test
  void aChangedChunkRejectsTheVectorCalculatedFromItsPreviousContent() {
    UUID chunk = chunk();
    PendingChunk claimed = claim(chunk);
    jdbc.update("update llm.rag_chunks set content = 'contenido actualizado' where id = ?", chunk);
    assertThat(store.update(List.of(vector(claimed)))).isZero();
    store.release(List.of(claimed));
  }

  @Test
  void aRetiredDocumentAndAMismatchedModelCannotReceiveALateVector() {
    UUID chunk = chunk();
    PendingChunk claimed = claim(chunk);
    assertThat(store.update(List.of(new EmbeddedChunk(chunk, new float[768], "another:model", claimed)))).isZero();
    jdbc.update("update llm.rag_documents set active = false where id = ?", documents.getFirst());
    assertThat(store.update(List.of(vector(claimed)))).isZero();
    store.release(List.of(claimed));
  }

  @Test
  void theServiceCallsEmbeddingsWithoutAnAmbientTransaction() {
    UUID chunk = chunk();
    PendingChunk claimed = claim(chunk);
    store.release(List.of(claimed));
    var embeddings = mock(EmbeddingInvocationService.class);
    when(embeddings.embedBatch(anyList(), any())).thenAnswer(invocation -> {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
      String model = claimed.expectedModel();
      int separator = model.indexOf(':');
      return List.of(new EmbeddingResult(new float[768], model.substring(0, separator), model.substring(separator + 1)));
    });
    assertThat(new RagReindexService(store, embeddings, 1, 1000).reindexNextBatch()).isEqualTo(1);
  }

  private PendingChunk claim(UUID chunk) {
    List<PendingChunk> claimed = store.claimBatch(1000);
    store.release(claimed.stream().filter(row -> !row.id().equals(chunk)).toList());
    return claimed.stream().filter(row -> row.id().equals(chunk)).findFirst().orElseThrow();
  }

  private static EmbeddedChunk vector(PendingChunk claim) {
    return new EmbeddedChunk(claim.id(), new float[768], claim.expectedModel(), claim);
  }

  private UUID chunk() {
    UUID document = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID chunk = UUID.randomUUID();
    documents.add(document);
    jdbc.update("insert into llm.rag_documents(id, course_cohort_id, file_name, file_size_bytes, page_count, chunk_count, active)"
        + " values (?, ?, 'fencing-fixture.pdf', 1, 1, 1, true)", document, course);
    jdbc.update("insert into llm.rag_chunks(id, document_id, document_name, page_number, chunk_index, content)"
        + " values (?, ?, 'fixture', 1, 0, 'contenido original')", chunk, document);
    return chunk;
  }
}
