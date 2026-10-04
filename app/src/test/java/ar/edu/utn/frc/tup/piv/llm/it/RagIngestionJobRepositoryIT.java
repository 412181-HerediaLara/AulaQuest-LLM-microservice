package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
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

  /** Cohorte estable de los tests que repiten el mismo material: la cola deduplica por
   * {@code course_cohort_id + content_id + version}, así que un {@code UUID} nuevo en cada
   * llamada haría que cada encolado pareciera distinto. */
  private final UUID cohort = UUID.randomUUID();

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

  /** Cada job necesita su propio material: la cola deduplica por
   * {@code course_cohort_id + content_id + version} (idempotencia de US #4446). */
  private RagIngestionJob enqueued() {
    return enqueued(cohort, UUID.randomUUID().toString(), 1).orElseThrow();
  }

  /** @param contentId material a procesar
   * @param version versión del material
   * @return el trabajo encolado, o vacío si ese material ya esperaba */
  private Optional<RagIngestionJob> enqueued(String contentId, int version) {
    return enqueued(cohort, contentId, version);
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId material a procesar
   * @param version versión del material
   * @return el trabajo encolado, o vacío si ese material ya esperaba */
  private Optional<RagIngestionJob> enqueued(
      UUID courseCohortId, String contentId, int version) {
    return repository.enqueue(
        courseCohortId,
        new RagIngestionJob.Source(
            contentId,
            SourceType.LINK,
            "https://x",
            null,
            version,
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
    forceState(job.id(), "RUNNING", 4, OffsetDateTime.now().minusHours(2));

    repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 4);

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
  void theSameMaterialAndVersionIsNotEnqueuedTwiceWhileItIsQueued() {
    String contentId = UUID.randomUUID().toString();

    assertThat(enqueued(contentId, 1)).isPresent();
    assertThat(enqueued(contentId, 1)).isEmpty();
  }

  @Test
  void theSameMaterialAndVersionIsNotEnqueuedTwiceWhileItIsRunning() {
    String contentId = UUID.randomUUID().toString();
    enqueued(contentId, 1);
    repository.claimNextQueued();

    assertThat(enqueued(contentId, 1)).isEmpty();
  }

  @Test
  void aNewerVersionOfTheSameMaterialIsNotSwallowedByAPendingOne() {
    String contentId = UUID.randomUUID().toString();
    enqueued(contentId, 1);

    // Si la deduplicara solo por content_id, la v2 se descartaría y el material
    // indexado quedaría viejo para siempre.
    assertThat(enqueued(contentId, 2)).isPresent();
  }

  @Test
  void aFinishedMaterialCanBeEnqueuedAgain() {
    String contentId = UUID.randomUUID().toString();
    RagIngestionJob job = enqueued(contentId, 1).orElseThrow();
    forceState(job.id(), "SUCCEEDED", 1, OffsetDateTime.now());

    assertThat(enqueued(contentId, 1)).isPresent();
  }

  @Test
  void twoCohortsEnqueueTheirOwnJobForTheSameSharedContentId() {
    String contentId = UUID.randomUUID().toString();
    UUID otherCohort = UUID.randomUUID();

    // Sin la cohorte en la clave de deduplicación, la segunda cohorte no tendría
    // job propio y su material quedaría sin vectorizar para siempre.
    assertThat(enqueued(contentId, 1)).isPresent();
    assertThat(enqueued(otherCohort, contentId, 1)).isPresent();

    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.rag_ingestion_jobs where content_id = ?",
                Integer.class,
                contentId))
        .isEqualTo(2);
  }

  @Test
  void theSameMaterialAndVersionIsStillNotEnqueuedTwiceWithinTheSameCohort() {
    String contentId = UUID.randomUUID().toString();
    UUID otherCohort = UUID.randomUUID();

    enqueued(otherCohort, contentId, 1);

    assertThat(enqueued(contentId, 1)).isPresent();
    assertThat(enqueued(contentId, 1)).isEmpty();
  }

  @Test
  void simultaneousRequestsForTheSameMaterialEnqueueItOnlyOnce() throws InterruptedException {
    String contentId = UUID.randomUUID().toString();
    CountDownLatch startTogether = new CountDownLatch(1);
    List<Optional<RagIngestionJob>> results = Collections.synchronizedList(new ArrayList<>());
    List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());

    List<Thread> threads = new ArrayList<>();
    for (int request = 0; request < 2; request++) {
      threads.add(
          Thread.ofPlatform()
              .unstarted(
                  () -> {
                    try {
                      startTogether.await();
                      results.add(enqueued(contentId, 1));
                    } catch (InterruptedException interrupted) {
                      Thread.currentThread().interrupt();
                      failures.add(interrupted);
                    }
                  }));
    }
    threads.forEach(Thread::start);
    startTogether.countDown();
    for (Thread thread : threads) {
      thread.join();
    }

    assertThat(failures).isEmpty();
    // El advisory lock transaccional serializa los dos INSERT: sin él, bajo READ
    // COMMITTED ambos pasarían el NOT EXISTS y el material se descargaría dos veces.
    assertThat(results).hasSize(2).filteredOn(Optional::isPresent).hasSize(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.rag_ingestion_jobs where content_id = ?",
                Integer.class,
                contentId))
        .isEqualTo(1);
  }

  @Test
  void cancelOpenForDiscardsOnlyTheOpenJobsOfThatMaterial() {
    UUID cohort = UUID.randomUUID();
    String contentId = UUID.randomUUID().toString();
    // Versiones distintas porque la cola deduplica por
    // course_cohort_id + content_id + version: dos encolados del mismo par solo
    // valdrían en el primero.
    RagIngestionJob queued = enqueued(cohort, contentId, 1).orElseThrow();
    RagIngestionJob running = enqueued(cohort, contentId, 2).orElseThrow();
    RagIngestionJob finished = enqueued(cohort, contentId, 3).orElseThrow();
    RagIngestionJob otherCohort =
        enqueued(UUID.randomUUID(), UUID.randomUUID().toString(), 1).orElseThrow();
    RagIngestionJob otherContent =
        enqueued(cohort, UUID.randomUUID().toString(), 1).orElseThrow();
    forceState(running.id(), "RUNNING", 1, OffsetDateTime.now());
    forceState(finished.id(), "SUCCEEDED", 1, OffsetDateTime.now());

    assertThat(repository.cancelOpenFor(cohort, contentId)).isEqualTo(2);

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