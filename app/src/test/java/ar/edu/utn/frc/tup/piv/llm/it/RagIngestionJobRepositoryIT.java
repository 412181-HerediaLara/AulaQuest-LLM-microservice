package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort.RecoveredJobs;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Integración real (Postgres + Flyway) de la cola de ingesta RAG (EP-09). */
class RagIngestionJobRepositoryIT extends AbstractIntegrationIT {
  /** Primer peldaño del backoff del worker: el que se aplica al reencolar un huérfano. */
  private static final Duration RETRY_DELAY = Duration.ofSeconds(30);

  @Autowired RagIngestionJobRepository repository;
  @Autowired JdbcTemplate jdbc;
  @Autowired TransactionTemplate transactions;
  @Autowired ar.edu.utn.frc.tup.piv.llm.application.worker.RagIngestionFailureReporter reporter;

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
    ownCourse(cohort);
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

  @Test
  void retirementWithoutMaterialIsPersistentAndIdempotentWithoutBlockingRepublication() {
    String material = UUID.randomUUID().toString();
    repository.recordRetirement(cohort, material, 1);
    repository.recordRetirement(cohort, material, 1);
    assertThat(jdbc.queryForObject("select count(*) from llm.rag_material_retirements"
        + " where course_cohort_id = ? and content_id = ?", Integer.class, cohort, material)).isEqualTo(1);
    assertThat(enqueued(cohort, material, 1)).isPresent();
    jdbc.update("delete from llm.rag_material_retirements where course_cohort_id = ?", cohort);
  }

  @Test
  void reclaimedGenerationFencesOldIndexingHeartbeatAndFinalization() {
    RagIngestionJob queued = enqueued();
    RagIngestionJob old = repository.claimNextQueued().orElseThrow();
    jdbc.update("update llm.rag_ingestion_jobs set updated_at = now() - interval '1 hour' where id = ?", queued.id());
    repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(10), 4, Duration.ZERO);
    RagIngestionJob current = repository.claimNextQueued().orElseThrow();
    assertThat(current.progress().claimGeneration()).isAfter(old.progress().claimGeneration());
    assertThat(Boolean.TRUE.equals(transactions.execute(status -> repository.lockClaim(old)))).isFalse();
    assertThat(Boolean.TRUE.equals(transactions.execute(status -> repository.lockClaim(current)))).isTrue();
    jdbc.update("update llm.rag_ingestion_jobs set updated_at = now() - interval '1 minute' where id = ?", queued.id());
    OffsetDateTime before = repository.findById(queued.id()).orElseThrow().updatedAt();
    repository.touchClaims(List.of(old));
    assertThat(repository.findById(queued.id()).orElseThrow().updatedAt()).isEqualTo(before);
    assertThat(repository.isCurrentClaim(old)).isFalse();
    assertThat(repository.isCurrentClaim(current)).isTrue();
    reporter.reportFailed(old, old.attempts() + 1, "SYNTHETIC_FAILURE", "PROCESSING_ERROR");
    assertThat(repository.findById(queued.id()).orElseThrow().state()).isEqualTo(RagJobState.RUNNING);
    assertEqualsEventsFor(queued, 0);
    reporter.reportFailed(current, current.attempts() + 1, "SYNTHETIC_FAILURE", "PROCESSING_ERROR");
    assertThat(repository.findById(queued.id()).orElseThrow().state()).isEqualTo(RagJobState.FAILED);
    assertEqualsEventsFor(queued, 1);
    var cleaned = new java.util.concurrent.atomic.AtomicBoolean();
    reporter.releaseOwned(old, () -> cleaned.set(true));
    assertThat(cleaned).isFalse();
    reporter.releaseOwned(current, () -> cleaned.set(true));
    assertThat(cleaned).isTrue();
    repository.enqueue(current.courseCohortId(), current.source()).orElseThrow();
    cleaned.set(false);
    reporter.releaseOwned(current, () -> cleaned.set(true));
    assertThat(cleaned).as("otro trabajo del mismo material conserva su copia").isFalse();
  }

  private void assertEqualsEventsFor(RagIngestionJob job, int expected) {
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where message_key = ?",
        Integer.class, job.contentId())).isEqualTo(expected);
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

  private void forceState(UUID id, RagJobState state, int attempts, OffsetDateTime updatedAt) {
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = ?, attempts = ?, updated_at = ? where id = ?",
        state.name(),
        attempts,
        updatedAt,
        id);
  }

  private RagJobState stateOf(UUID id) {
    return jdbc.queryForObject(
        "select state from llm.rag_ingestion_jobs where id = ?", RagJobState.class, id);
  }

  /** `event_dead_letter` es append-only (V38, trigger `prevent_mutation`): no se puede
   * limpiar entre tests, así que cada uno lee solo las filas de su propio trabajo. */
  private List<String> deadLetterReasonsFor(UUID jobId) {
    return jdbc.queryForList(
        "select reason from llm.event_dead_letter where payload ->> 'job_id' = ?",
        String.class,
        jobId.toString());
  }

  /** El `payload` JSONB de V60 se consulta por campo, sin parsear `raw_value` como
   * texto: es lo que va a consumir el operador cuando reinyecte el trabajo. Los
   * campos salen extraídos por Postgres porque el driver devuelve jsonb como PGobject. */
  private Map<String, Object> payloadOf(UUID jobId) {
    return jdbc.queryForMap(
        "select payload ->> 'job_id' as job_id,"
            + " payload ->> 'course_cohort_id' as course_cohort_id,"
            + " payload ->> 'content_id' as content_id,"
            + " payload ->> 'version' as version,"
            + " payload ->> 'attempts' as attempts"
            + " from llm.event_dead_letter where payload ->> 'job_id' = ?",
        jobId.toString());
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

  // Registro 2026-11-17 (V286): el idioma que declara Cursos se guarda con el trabajo y vuelve al
  // releerlo; antes se perdía al encolar.
  @Test
  void theDeclaredLanguageIsKeptWithTheJob() {
    RagIngestionJob job = repository.enqueue(cohort, new RagIngestionJob.Source(
        "material-en-" + UUID.randomUUID(), SourceType.LINK, "https://x", null, 1,
        new RagIngestionJob.Correlation("tp", "req"), null, null, null, null, null, null, null,
        "en", null, null, null, null, null)).orElseThrow();

    assertThat(repository.findById(job.id()).orElseThrow().source().language()).isEqualTo("en");
    assertThat(repository.findById(enqueued().id()).orElseThrow().source().language()).isNull();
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
        RagJobState.RUNNING,
        1,
        OffsetDateTime.now().minusHours(2));

    RecoveredJobs recovered =
        repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3, RETRY_DELAY);

    assertThat(recovered.discarded()).isEmpty();
    RagIngestionJob found = repository.findById(job.id()).orElseThrow();
    assertThat(found.state()).isEqualTo(RagJobState.QUEUED);
    assertThat(found.attempts()).isEqualTo(2);
    assertThat(found.lastError()).isEqualTo("WORKER_INTERRUPTED");
    // Sin este push el huérfano volvía a ser reclamable en el mismo tick y el
    // backoff configurado nunca llegaba a aplicarse.
    assertThat(nextAttemptAt(job.id()))
        .isAfter(OffsetDateTime.now().plusSeconds(RETRY_DELAY.toSeconds() - 5));
  }

  /** El heartbeat renueva updated_at: un job largo en curso no se recupera como
   * huérfano mientras esta instancia sigue viva. */
  @Test
  void aHeartbeatPreventsAStaleRunningJobFromBeingRecovered() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now().minusHours(2));

    repository.touchRunning(List.of(job.id()));

    assertThat(
            repository
                .recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3, RETRY_DELAY)
                .isEmpty())
        .isTrue();
    assertThat(repository.findById(job.id()).orElseThrow().state())
        .isEqualTo(RagJobState.RUNNING);
  }

  /** La URL prefirmada es un secreto y vence en 30 min: no se conserva tras cerrar el job. */
  @Test
  void markSucceededPurgesThePresignedUrl() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 0, OffsetDateTime.now());

    repository.markSucceeded(job.id(), aDocument());

    assertThat(repository.findById(job.id()).orElseThrow().source().url()).isNull();
  }

  @Test
  void markDeadLetterPurgesThePresignedUrl() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 0, OffsetDateTime.now());

    repository.markDeadLetter(job.id(), 1, "PERMANENT_ERROR");

    assertThat(repository.findById(job.id()).orElseThrow().source().url()).isNull();
  }

  /** #3964/seguridad: en un job con descriptor, FAILED purga la URL prefirmada
   * y por lo tanto no se puede reintentar sin republicar. */
  @Test
  void markFailedPurgesThePresignedUrlOfAReferenceJobAndBlocksRetry() {
    RagIngestionJob job = enqueuedDescriptor();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());

    repository.markFailed(job.id(), 1, "QUALITY_BELOW_THRESHOLD");

    assertThat(repository.findById(job.id()).orElseThrow().source().url()).isNull();
    assertThat(repository.retryFailed(job.id())).isFalse();
  }

  /** Los jobs sin descriptor (LINK/VIDEO/legacy) conservan su URL y sí se reintentan. */
  @Test
  void markFailedKeepsTheUrlOfAJobWithoutDescriptorSoItCanBeRetried() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());

    repository.markFailed(job.id(), 1, "QUALITY_BELOW_THRESHOLD");

    assertThat(repository.findById(job.id()).orElseThrow().source().url()).isEqualTo("https://x");
    assertThat(repository.retryFailed(job.id())).isTrue();
  }

  /** Un DLQ por interrupción del worker se puede devolver a la cola cuando una
   * persona corrigió la causa raíz; cualquier otro DLQ queda terminal. */
  @Test
  void onlyWorkerInterruptedDeadLettersCanBeRetried() {
    RagIngestionJob interrupted = enqueued();
    forceState(interrupted.id(), RagJobState.DEAD_LETTER, 4, OffsetDateTime.now());
    jdbc.update(
        "update llm.rag_ingestion_jobs set last_error = 'WORKER_INTERRUPTED' where id = ?",
        interrupted.id());
    RagIngestionJob permanent = enqueued();
    forceState(permanent.id(), RagJobState.DEAD_LETTER, 4, OffsetDateTime.now());
    jdbc.update(
        "update llm.rag_ingestion_jobs set last_error = 'PROCESSING_ERROR' where id = ?",
        permanent.id());

    assertThat(repository.retryFailed(interrupted.id())).isTrue();
    assertThat(repository.findById(interrupted.id()).orElseThrow().state())
        .isEqualTo(RagJobState.QUEUED);
    assertThat(repository.retryFailed(permanent.id())).isFalse();
    assertThat(repository.findById(permanent.id()).orElseThrow().state())
        .isEqualTo(RagJobState.DEAD_LETTER);
  }

  @Test
  void aDeadLetterWithoutUrlCannotBeRetried() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.DEAD_LETTER, 4, OffsetDateTime.now());
    jdbc.update(
        "update llm.rag_ingestion_jobs set last_error = 'WORKER_INTERRUPTED', url = null"
            + " where id = ?",
        job.id());

    assertThat(repository.retryFailed(job.id())).isFalse();
    assertThat(stateOf(job.id())).isEqualTo(RagJobState.DEAD_LETTER);
  }

  private RagIngestionJob enqueuedDescriptor() {
    return enqueuedDescriptor(null, null);
  }

  private RagIngestionJob enqueuedDescriptor(String unit, String topic) {
    return repository
        .enqueue(
            cohort,
            new RagIngestionJob.Source(
                UUID.randomUUID().toString(),
                SourceType.FILE,
                "https://storage.internal/f.pdf?sig=x",
                null,
                1,
                null,
                "course-materials/cohorts/x/f.pdf",
                "a".repeat(64),
                "application/pdf",
                "f.pdf",
                2048L,
                unit,
                topic,
                null, null, null, null, null, null))
        .orElseThrow();
  }

  @Test
  void anOfficeMediaTypeLongerThanSixtyFourCharactersIsPersisted() {
    // El MIME de un .pptx mide 73 caracteres: no entraba en el VARCHAR(64) de V89.
    String pptx = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    RagIngestionJob job =
        repository
            .enqueue(
                cohort,
                new RagIngestionJob.Source(
                    UUID.randomUUID().toString(),
                    SourceType.FILE,
                    "https://storage.internal/clase.pptx?sig=x",
                    null,
                    1,
                    null,
                    "course-materials/cohorts/x/clase.pptx",
                    "a".repeat(64),
                    pptx,
                    "clase.pptx",
                    2048L,
                    null,
                    null,
                    null, null, null, null, null, null))
            .orElseThrow();

    assertThat(repository.findById(job.id()).orElseThrow().source().mediaType())
        .isEqualTo(pptx);
  }

  @Test
  void descriptorUnitAndTopicSurviveQueueClaimAndRetry() {
    RagIngestionJob job = enqueuedDescriptor("Unidad 1", "Vectores");

    assertThat(repository.findById(job.id()).orElseThrow().source())
        .extracting(RagIngestionJob.Source::unit, RagIngestionJob.Source::topic)
        .containsExactly("Unidad 1", "Vectores");
    repository.claimNextQueued();
    repository.requeue(job.id(), 1, OffsetDateTime.now().minusSeconds(1), "temporary failure");

    assertThat(repository.findById(job.id()).orElseThrow().source())
        .extracting(RagIngestionJob.Source::unit, RagIngestionJob.Source::topic)
        .containsExactly("Unidad 1", "Vectores");
  }

  @Test
  void legacyJobsReadNullUnitAndTopic() {
    RagIngestionJob job = enqueued();

    assertThat(repository.findById(job.id()).orElseThrow().source())
        .extracting(RagIngestionJob.Source::unit, RagIngestionJob.Source::topic)
        .containsExactly(null, null);
  }

  @Test
  void uploadedBySurvivesQueueAndClaim() {
    UUID uploader = UUID.randomUUID();
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            "uploaded-content-1",
            SourceType.LINK,
            "https://x",
            null,
            1,
            new RagIngestionJob.Correlation("tp", "req"),
            null, null, null, null, null, null, null, null, null, null, null, null, uploader);
    RagIngestionJob job = repository.enqueue(cohort, source).orElseThrow();

    assertThat(repository.findById(job.id()).orElseThrow().uploadedBy())
        .isEqualTo(uploader);
    RagIngestionJob claimed = repository.claimNextQueued().orElseThrow();
    assertThat(claimed.uploadedBy()).isEqualTo(uploader);
  }

  @Test
  void legacyJobsReadNullUploadedBy() {
    RagIngestionJob job = enqueued();

    assertThat(repository.findById(job.id()).orElseThrow().uploadedBy())
        .isNull();
  }

  /** `next_attempt_at` crudo: {@code RagIngestionJob.Progress} no lo expone. */
  private OffsetDateTime nextAttemptAt(UUID jobId) {
    return jdbc.queryForObject(
        "select next_attempt_at from llm.rag_ingestion_jobs where id = ?",
        OffsetDateTime.class,
        jobId);
  }

  @Test
  void aRecoveredJobIsNotClaimableUntilTheRetryDelayElapses() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now().minusHours(2));

    repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3, RETRY_DELAY);

    // Sin el retraso el tick siguiente lo reclamaba y el backoff no llegaba a
    // aplicarse: el trabajo perdido se reintentaba en bucle sobre una plataforma
    // que ya había demostrado que no termina.
    assertThat(repository.claimNextQueued()).isEmpty();
    jdbc.update(
        "update llm.rag_ingestion_jobs set next_attempt_at = now() - interval '1 second'"
            + " where id = ?",
        job.id());

    assertThat(repository.claimNextQueued()).isPresent();
    assertThat(stateOf(job.id())).isEqualTo(RagJobState.RUNNING);
  }

  @Test
  void aStaleJobThatExhaustedItsAttemptsGoesToTheDeadLetterQueue() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 4, OffsetDateTime.now().minusHours(2));

    RecoveredJobs recovered =
        repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 4, RETRY_DELAY);

    // El reporte devuelve los descartes para que quien orchestra emita un aviso
    // por trabajo, sin tener que volver a consultar la fila ya cerrada.
    assertThat(recovered.discarded()).extracting(RagIngestionJob::id).containsExactly(job.id());
    RagIngestionJob found = repository.findById(job.id()).orElseThrow();
    assertThat(found.state()).isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(found.lastError()).isEqualTo("WORKER_INTERRUPTED");
    assertThat(found.source().url())
        .as("la URL se conserva para que el reintento de WORKER_INTERRUPTED pueda reanudar")
        .isEqualTo(job.source().url());
    assertThat(repository.claimNextQueued()).isEmpty();
    assertThat(payloadOf(job.id()))
        .containsEntry("attempts", "4")
        .containsEntry("content_id", job.contentId())
        .containsEntry("course_cohort_id", job.courseCohortId().toString());
  }

  @Test
  void aFreshRunningJobIsLeftAlone() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now().minusMinutes(2));

    assertThat(repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3, RETRY_DELAY).isEmpty()).isTrue();
    assertThat(stateOf(job.id())).isEqualTo(RagJobState.RUNNING);
  }

  @Test
  void queuedAndFinishedJobsAreNeverRecovered() {
    RagIngestionJob queued = enqueued();
    RagIngestionJob done = enqueued();
    forceState(done.id(), RagJobState.SUCCEEDED, 0, OffsetDateTime.now().minusHours(5));

    assertThat(repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 3, RETRY_DELAY).isEmpty()).isTrue();
    assertThat(stateOf(queued.id())).isEqualTo(RagJobState.QUEUED);
    assertThat(stateOf(done.id())).isEqualTo(RagJobState.SUCCEEDED);
  }

  @Test
  void markSucceededOnlyClosesAJobThatIsStillRunning() {
    RagIngestionJob running = enqueued();
    RagIngestionJob queued = enqueued();
    forceState(running.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());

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
    forceState(running.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());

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
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());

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
    forceState(job.id(), RagJobState.SUCCEEDED, 1, OffsetDateTime.now());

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
  void aClaimSkipsTheRowThatAnotherTransactionIsHolding() throws InterruptedException {
    enqueued(UUID.randomUUID().toString(), 1);
    enqueued(UUID.randomUUID().toString(), 1);
    CountDownLatch holderIsLocking = new CountDownLatch(1);
    CountDownLatch releaseHolder = new CountDownLatch(1);
    AtomicReference<UUID> takenByHolder = new AtomicReference<>();
    AtomicReference<Throwable> failure = new AtomicReference<>();

    // El lock se toma dentro de una transacción que NO confirma: la colisión queda
    // garantizada por construcción. Con dos hilos y un countDown() a la vez la
    // segunda consulta corría a su aire y el test fallaba de forma intermitente,
    // sin que hubiera ningún cambio en producción detrás.
    Thread holder =
        Thread.ofPlatform()
            .unstarted(
                () -> {
                  try {
                    transactions.executeWithoutResult(
                        status -> {
                          takenByHolder.set(repository.claimNextQueued().orElseThrow().id());
                          holderIsLocking.countDown();
                          await(releaseHolder);
                        });
                  } catch (RuntimeException crashed) {
                    failure.compareAndSet(null, crashed);
                    holderIsLocking.countDown();
                  }
                });
    holder.start();
    assertThat(holderIsLocking.await(10, TimeUnit.SECONDS)).isTrue();

    Optional<RagIngestionJob> claimed = repository.claimNextQueued();

    releaseHolder.countDown();
    holder.join();
    assertThat(failure.get()).isNull();

    // SKIP LOCKED reparte el trabajo en vez de duplicarlo ni esperar en cola: sin
    // él, esta llamada quedaría bloqueada hasta que el holder confirmara.
    assertThat(claimed).isPresent();
    assertThat(claimed.get().id()).isNotEqualTo(takenByHolder.get());
    // Ambos trabajos tienen dueño: no quedó ninguno en la cola.
    assertThat(repository.claimNextQueued()).isEmpty();
  }

  /** Espera acotada al latch: sin timeout, un fallo del holder deja el test colgado. */
  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("timeout esperando al latch del IT");
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }

  @Test
  void aThirdClaimFindsNothingOnceBothJobsAreTaken() {
    enqueued(UUID.randomUUID().toString(), 1);
    enqueued(UUID.randomUUID().toString(), 1);

    assertThat(repository.claimNextQueued()).isPresent();
    assertThat(repository.claimNextQueued()).isPresent();
    assertThat(repository.claimNextQueued()).isEmpty();
  }

  @Test
  void cancelOpenForDiscardsOnlyTheOpenJobsOfThatMaterial() {
    UUID cohort = UUID.randomUUID();
    UUID otherCohortId = UUID.randomUUID();
    ownCourse(cohort);
    ownCourse(otherCohortId);
    String contentId = UUID.randomUUID().toString();
    // Versiones distintas porque la cola deduplica por
    // course_cohort_id + content_id + version: dos encolados del mismo par solo
    // valdrían en el primero.
    RagIngestionJob queued = enqueued(cohort, contentId, 1).orElseThrow();
    RagIngestionJob running = enqueued(cohort, contentId, 2).orElseThrow();
    RagIngestionJob finished = enqueued(cohort, contentId, 3).orElseThrow();
    RagIngestionJob otherCohort =
        enqueued(otherCohortId, UUID.randomUUID().toString(), 1).orElseThrow();
    RagIngestionJob otherContent =
        enqueued(cohort, UUID.randomUUID().toString(), 1).orElseThrow();
    forceState(running.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());
    forceState(finished.id(), RagJobState.SUCCEEDED, 1, OffsetDateTime.now());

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
  void aDiscardedJobIsAlsoTracedInTheDeadLetterTable() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());

    repository.markDeadLetter(job.id(), 1, "SOURCE_REJECTED");

    // CA2: el estado DEAD_LETTER solo no deja rastro auditable de qué se descartó.
    assertThat(deadLetterReasonsFor(job.id())).containsExactly("SOURCE_REJECTED");
    assertThat(
            jdbc.queryForObject(
                "select message_key from llm.event_dead_letter where payload ->> 'job_id' = ?",
                String.class,
                job.id().toString()))
        .isEqualTo(cohort.toString());
  }

  @Test
  void discardingAJobThatIsNotRunningLeavesNoDeadLetterTrace() {
    RagIngestionJob job = enqueued();

    repository.markDeadLetter(job.id(), 1, "no aplica");

    // El UPDATE va antes que el insert: una fila de dead-letter sin job
    // descartado sería ruido para quien investigue.
    assertThat(deadLetterReasonsFor(job.id())).isEmpty();
  }

  @Test
  void aStaleExhaustedJobIsAlsoTracedInTheDeadLetterTable() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 4, OffsetDateTime.now().minusHours(2));

    repository.recoverStaleRunning(OffsetDateTime.now().minusMinutes(15), 4, RETRY_DELAY);

    assertThat(deadLetterReasonsFor(job.id())).containsExactly("WORKER_INTERRUPTED");
  }

  @Test
  void removingAMaterialIsNotRecordedAsADeadLetterFailure() {
    RagIngestionJob job = enqueued();

    repository.cancelOpenFor(job.courseCohortId(), job.contentId());

    // La baja es deliberada, no un fallo de ingesta: el worker tampoco emite evento,
    // así que no debe ensuciar la dead-letter.
    assertThat(deadLetterReasonsFor(job.id())).isEmpty();
  }

  @Test
  void isRunningTurnsFalseAsSoonAsTheMaterialIsRemoved() {
    RagIngestionJob job = enqueued();
    assertThat(repository.isRunning(job.id())).isFalse();

    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());
    assertThat(repository.isRunning(job.id())).isTrue();

    repository.cancelOpenFor(job.courseCohortId(), job.contentId());

    // El indexador consulta esto antes de persistir: en falso es lo que aborta
    // la indexación en vuelo y evita resucitar el material dado de baja.
    assertThat(repository.isRunning(job.id())).isFalse();
  }

  @Test
  void isRunningLocksTheJobSoARemovalWaitsForTheIndexingToCommit() {
    RagIngestionJob job = enqueued();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());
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

  private RagIngestionJob enqueuedSection() {
    var source = new RagIngestionJob.Source(
        "sec-" + UUID.randomUUID(), SourceType.SECTION, null, null, 1,
        new RagIngestionJob.Correlation("tp-sec", "req-sec"));
    return repository.enqueue(cohort, source,
        ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent.of("<p>Contenido</p>", "HTML"))
        .orElseThrow();
  }

  @Test
  void failedSectionWithInlineContentCanBeRetried() {
    RagIngestionJob job = enqueuedSection();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());
    repository.markFailed(job.id(), 1, "QUALITY_BELOW_THRESHOLD");

    assertThat(repository.retryFailed(job.id())).isTrue();
    RagIngestionJob retried = repository.findById(job.id()).orElseThrow();
    assertThat(retried.state()).isEqualTo(RagJobState.QUEUED);
    assertThat(retried.inlineContent()).isEqualTo("<p>Contenido</p>");
  }

  @Test
  void oldDeferredSectionDoesNotExpireAndCanResume() {
    RagIngestionJob job = enqueuedSection();
    forceState(job.id(), RagJobState.RUNNING, 2, OffsetDateTime.now());
    jdbc.update("update llm.rag_ingestion_jobs set created_at = now() - interval '48 hours' where id = ?",
        job.id());
    assertThat(repository.deferNoAi(job.id())).isTrue();

    assertThat(repository.expireDeferred(cohort, 24)).isZero();
    assertThat(stateOf(job.id())).isEqualTo(RagJobState.DEFERRED_NO_AI);
    assertThat(repository.resumeDeferred(cohort, 24)).isEqualTo(1);
    RagIngestionJob resumed = repository.findById(job.id()).orElseThrow();
    assertThat(resumed.state()).isEqualTo(RagJobState.QUEUED);
    assertThat(resumed.attempts()).isZero();
    assertThat(resumed.inlineContent()).isEqualTo("<p>Contenido</p>");
  }

  @Test
  void enqueuingAndClaimingSectionPreservesInlineContentAndFormat() {
    String contentId = "sec-" + UUID.randomUUID();
    String inlineContent = "<h2>Título</h2><p>Contenido teórico</p>";
    String inlineFormat = "HTML";
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            contentId,
            SourceType.SECTION,
            null,
            null,
            1,
            new RagIngestionJob.Correlation("tp-sec", "req-sec"),
            null,
            null,
            null,
            "Sección 1",
            (long) inlineContent.length(),
            "Unidad 1",
            "Tema 1",
            "es",
            null,
            null,
            null,
            null,
            UUID.randomUUID());

    Optional<RagIngestionJob> enqueued =
        repository.enqueue(cohort, source, ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent.of(inlineContent, inlineFormat));
    assertThat(enqueued).isPresent();
    assertThat(enqueued.get().inlineContent()).isEqualTo(inlineContent);
    assertThat(enqueued.get().inlineFormat()).isEqualTo(inlineFormat);

    Optional<RagIngestionJob> claimed = repository.claimNextQueued();
    assertThat(claimed).isPresent();
    assertThat(claimed.get().sourceType()).isEqualTo(SourceType.SECTION);
    assertThat(claimed.get().inlineContent()).isEqualTo(inlineContent);
    assertThat(claimed.get().inlineFormat()).isEqualTo(inlineFormat);
  }


  @Test
  void terminalSectionJobsAreNotReportedAsMissingResults() {
    RagIngestionJob job = enqueuedSection();
    forceState(job.id(), RagJobState.SUCCEEDED, 1, OffsetDateTime.now().minusMinutes(30));

    var observation =
        repository.observeMaterialResults(OffsetDateTime.now().minusHours(2), OffsetDateTime.now());

    assertThat(observation.missing()).extracting(RagIngestionJob::id).doesNotContain(job.id());
  }

  @Test
  void retiringAMaterialPurgesTheInlineTextOfItsFailedSection() {
    RagIngestionJob job = enqueuedSection();
    forceState(job.id(), RagJobState.RUNNING, 1, OffsetDateTime.now());
    repository.markFailed(job.id(), 1, "QUALITY_BELOW_THRESHOLD");
    assertThat(repository.findById(job.id()).orElseThrow().inlineContent()).isNotNull();

    repository.cancelOpenFor(job.courseCohortId(), job.contentId());

    assertThat(repository.findById(job.id()).orElseThrow().inlineContent()).isNull();
    assertThat(stateOf(job.id())).isEqualTo(RagJobState.FAILED);
    assertThat(repository.retryFailed(job.id())).isFalse();
  }
}
