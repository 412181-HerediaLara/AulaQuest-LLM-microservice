package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Integración real (Postgres + Flyway) de la cola de ingesta RAG (EP-09). */
class RagIngestionJobRepositoryIT extends AbstractIntegrationIT {
  @Autowired RagIngestionJobRepository repository;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transactions;

  private final List<UUID> createdDocuments = new ArrayList<>();

  /** El contenedor es único por JVM y la cola es compartida: sin esto un test ve los jobs del
   * anterior y {@code claimNextQueued} deja de ser determinista. */
  @BeforeEach
  void emptyQueue() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
  }

  /** Borra solo los documentos que creó este test: los demás ITs comparten la tabla. */
  @AfterEach
  void removeOwnDocuments() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
    createdDocuments.forEach(id -> jdbc.update("delete from llm.rag_documents where id = ?", id));
    createdDocuments.clear();
  }

  private RagIngestionJob enqueued() {
    return enqueueFor(UUID.randomUUID(), "c1");
  }

  private RagIngestionJob enqueueFor(UUID courseCohortId, String contentId) {
    return repository.enqueue(
        courseCohortId,
        new RagIngestionJob.Source(
            contentId,
            SourceType.LINK,
            "https://x",
            null,
            1,
            new RagIngestionJob.Correlation("tp", "req")));
  }

  private void forceState(UUID id, String state, int attempts, OffsetDateTime updatedAt) {
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = ?, attempts = ?, updated_at = ? where id = ?",
        state,
        attempts,
        updatedAt,
        id);
  }

  private String stateOf(UUID id) {
    return jdbc.queryForObject(
        "select state from llm.rag_ingestion_jobs where id = ?", String.class, id);
  }

  /** `rag_ingestion_jobs.document_id` tiene FK a `rag_documents`: hay que crear el documento. */
  private UUID aDocument() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes,"
            + " page_count, chunk_count) values (?, ?, 'doc.pdf', 10, 1, 1)",
        id,
        UUID.randomUUID());
    createdDocuments.add(id);
    return id;
  }

  @Test
  void claimNextQueuedMarksTheJobAsRunningAndDoesNotRepeatIt() {
    RagIngestionJob job = enqueued();

    assertThat(repository.claimNextQueued()).isPresent();
    assertThat(repository.claimNextQueued()).isEmpty();
    assertThat(repository.findById(job.id()).orElseThrow().state()).isEqualTo(RagJobState.RUNNING);
  }

  @Test
  void recoversAStaleRunningJobBackIntoTheQueueAndCountsTheAttempt() {
    RagIngestionJob job = enqueued();
    forceState(
        job.id(),
        "RUNNING",
        1,
        OffsetDateTime.now().minusHours(2));

    int recovered = repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3);

    assertThat(recovered).isEqualTo(1);
    RagIngestionJob found = repository.findById(job.id()).orElseThrow();
    assertThat(found.state()).isEqualTo(RagJobState.QUEUED);
    assertThat(found.attempts()).isEqualTo(2);
    assertThat(found.lastError()).isEqualTo("WORKER_INTERRUPTED");
  }

  @Test
  void aRecoveredJobIsClaimableAgain() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), "RUNNING", 1, OffsetDateTime.now().minusHours(2));

    repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3);

    assertThat(repository.claimNextQueued()).isPresent();
    assertThat(stateOf(job.id())).isEqualTo("RUNNING");
  }

  @Test
  void aStaleJobThatExhaustedItsAttemptsGoesToTheDeadLetterQueue() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), "RUNNING", 3, OffsetDateTime.now().minusHours(2));

    repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3);

    RagIngestionJob found = repository.findById(job.id()).orElseThrow();
    assertThat(found.state()).isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(found.lastError()).isEqualTo("WORKER_INTERRUPTED");
    assertThat(repository.claimNextQueued()).isEmpty();
  }

  @Test
  void aFreshRunningJobIsLeftAlone() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), "RUNNING", 1, OffsetDateTime.now().minusMinutes(2));

    assertThat(repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3)).isZero();
    assertThat(stateOf(job.id())).isEqualTo("RUNNING");
  }

  @Test
  void queuedAndFinishedJobsAreNeverRecovered() {
    RagIngestionJob queued = enqueued();
    RagIngestionJob done = enqueued();
    forceState(done.id(), "SUCCEEDED", 0, OffsetDateTime.now().minusHours(5));

    assertThat(repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3)).isZero();
    assertThat(stateOf(queued.id())).isEqualTo("QUEUED");
    assertThat(stateOf(done.id())).isEqualTo("SUCCEEDED");
  }

  @Test
  void markSucceededOnlyClosesAJobThatIsStillRunning() {
    RagIngestionJob running = enqueued();
    RagIngestionJob queued = enqueued();
    forceState(running.id(), "RUNNING", 1, OffsetDateTime.now());

    repository.markSucceeded(running.id(), aDocument());
    repository.markSucceeded(queued.id(), aDocument());

    assertThat(repository.findById(running.id()).orElseThrow().state())
        .isEqualTo(RagJobState.SUCCEEDED);
    assertThat(repository.findById(queued.id()).orElseThrow().state()).isEqualTo(RagJobState.QUEUED);
    assertThat(repository.findById(queued.id()).orElseThrow().documentId()).isNull();
  }

  @Test
  void deadLetterAndRequeueOnlyActOnARunningJob() {
    RagIngestionJob running = enqueued();
    RagIngestionJob queued = enqueued();
    forceState(running.id(), "RUNNING", 1, OffsetDateTime.now());

    repository.markDeadLetter(queued.id(), 1, "no aplica");
    repository.requeue(queued.id(), 1, OffsetDateTime.now(), "no aplica");
    repository.markDeadLetter(running.id(), 1, "motivo real");

    assertThat(repository.findById(queued.id()).orElseThrow().state()).isEqualTo(RagJobState.QUEUED);
    assertThat(repository.findById(running.id()).orElseThrow().state())
        .isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(repository.findById(running.id()).orElseThrow().lastError()).isEqualTo("motivo real");
  }

  @Test
  void requeueMakesTheJobReadyAgainWithItsAttemptCounted() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), "RUNNING", 1, OffsetDateTime.now());

    repository.requeue(job.id(), 1, OffsetDateTime.now().minusSeconds(1), "timeout");

    RagIngestionJob found = repository.findById(job.id()).orElseThrow();
    assertThat(found.state()).isEqualTo(RagJobState.QUEUED);
    assertThat(found.attempts()).isEqualTo(1);
    assertThat(repository.claimNextQueued()).isPresent();
  }

  @Test
  void cancelOpenForDiscardsOnlyTheOpenJobsOfThatMaterial() {
    UUID cohort = UUID.randomUUID();
    RagIngestionJob queued = enqueueFor(cohort, "c1");
    RagIngestionJob running = enqueueFor(cohort, "c1");
    RagIngestionJob finished = enqueueFor(cohort, "c1");
    RagIngestionJob otherCohort = enqueueFor(UUID.randomUUID(), "c1");
    RagIngestionJob otherContent = enqueueFor(cohort, "c2");
    forceState(running.id(), "RUNNING", 1, OffsetDateTime.now());
    forceState(finished.id(), "SUCCEEDED", 1, OffsetDateTime.now());

    assertThat(repository.cancelOpenFor(cohort, "c1")).isEqualTo(2);

    assertThat(repository.findById(queued.id()).orElseThrow().lastError())
        .isEqualTo("MATERIAL_REMOVED");
    assertThat(repository.findById(queued.id()).orElseThrow().state())
        .isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(repository.findById(running.id()).orElseThrow().state())
        .isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(repository.findById(finished.id()).orElseThrow().state())
        .isEqualTo(RagJobState.SUCCEEDED);
    assertThat(repository.findById(otherCohort.id()).orElseThrow().state())
        .isEqualTo(RagJobState.QUEUED);
    assertThat(repository.findById(otherContent.id()).orElseThrow().state())
        .isEqualTo(RagJobState.QUEUED);
  }

  @Test
  void isRunningTurnsFalseAsSoonAsTheMaterialIsRemoved() {
    RagIngestionJob job = enqueued();
    assertThat(repository.isRunning(job.id())).isFalse();

    forceState(job.id(), "RUNNING", 1, OffsetDateTime.now());
    assertThat(repository.isRunning(job.id())).isTrue();

    repository.cancelOpenFor(job.courseCohortId(), job.contentId());

    // El indexador consulta esto antes de persistir: en falso es lo que aborta
    // la indexación en vuelo y evita resucitar el material dado de baja.
    assertThat(repository.isRunning(job.id())).isFalse();
  }

  @Test
  void isRunningLocksTheJobSoARemovalWaitsForTheIndexingToCommit() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), "RUNNING", 1, OffsetDateTime.now());
    CompletableFuture<Integer> removal = new CompletableFuture<>();

    transactions.executeWithoutResult(
        status -> {
          assertThat(repository.isRunning(job.id())).isTrue();
          removal.completeAsync(
              () -> repository.cancelOpenFor(job.courseCohortId(), job.contentId()));
          // Mientras la transacción de indexado sigue abierta, la baja no puede cancelar el job.
          assertThatThrownBy(() -> removal.get(500, TimeUnit.MILLISECONDS))
              .isInstanceOf(TimeoutException.class);
        });

    assertThat(removal.orTimeout(5, TimeUnit.SECONDS).join()).isEqualTo(1);
    assertThat(repository.isRunning(job.id())).isFalse();
  }
}
