package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Pruebas de integración sobre PostgreSQL para las operaciones de trabajos diferidos
 * por curso sin IA (DEFERRED_NO_AI), deduplicación, reanudación y cancelación.
 */
@DisplayName("RagIngestionJobRepository — Soporte de DEFERRED_NO_AI y no_ai_result_reported")
class RagIngestionJobDeferredRepositoryIT extends AbstractIntegrationIT {

  @Autowired
  private RagIngestionJobRepository repository;

  private final UUID cohort = UUID.randomUUID();
  private final String contentId = UUID.randomUUID().toString();

  @BeforeEach
  void cleanJobs() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
  }

  @AfterEach
  void tearDown() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
  }

  private RagIngestionJob enqueueJob(UUID cohortId, String materialId, int version, String url) {
    return repository.enqueue(
        cohortId,
        new RagIngestionJob.Source(
            materialId,
            SourceType.LINK,
            url,
            null,
            version,
            new RagIngestionJob.Correlation("tp-test", "req-test")))
        .orElseThrow();
  }

  @Test
  void deferNoAiPreservesUrlAndMarksNoAiResultReported() {
    String testUrl = "https://example.com/material-doc.pdf";
    RagIngestionJob job = enqueueJob(cohort, contentId, 1, testUrl);

    // Initial state is QUEUED; deferNoAi only operates on RUNNING
    boolean deferredWhileQueued = repository.deferNoAi(job.id());
    assertThat(deferredWhileQueued).isFalse();

    // Move to RUNNING (claimNextQueued or direct update)
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?",
        job.id());

    assertThat(repository.isNoAiResultReported(job.id())).isFalse();

    boolean deferred = repository.deferNoAi(job.id());
    assertThat(deferred).isTrue();

    // Verify database state: DEFERRED_NO_AI, url preserved, no_ai_result_reported = true
    RagJobState state = jdbc.queryForObject(
        "select state from llm.rag_ingestion_jobs where id = ?",
        RagJobState.class,
        job.id());
    assertThat(state).isEqualTo(RagJobState.DEFERRED_NO_AI);

    String preservedUrl = jdbc.queryForObject(
        "select url from llm.rag_ingestion_jobs where id = ?",
        String.class,
        job.id());
    assertThat(preservedUrl).isEqualTo(testUrl);

    assertThat(repository.isNoAiResultReported(job.id())).isTrue();
  }

  @Test
  void enqueueDeduplicatesWhenSameMaterialVersionIsDeferred() {
    RagIngestionJob job = enqueueJob(cohort, contentId, 1, "https://example.com/mat");
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?",
        job.id());
    repository.deferNoAi(job.id());

    // Attempting to enqueue same material and version must return empty
    Optional<RagIngestionJob> duplicated = repository.enqueue(
        cohort,
        new RagIngestionJob.Source(
            contentId,
            SourceType.LINK,
            "https://example.com/mat-v1-bis",
            null,
            1,
            new RagIngestionJob.Correlation("tp-dup", "req-dup")));
    assertThat(duplicated).isEmpty();

    // Enqueue for a new version (version 2) should succeed
    Optional<RagIngestionJob> version2 = repository.enqueue(
        cohort,
        new RagIngestionJob.Source(
            contentId,
            SourceType.LINK,
            "https://example.com/mat-v2",
            null,
            2,
            new RagIngestionJob.Correlation("tp-v2", "req-v2")));
    assertThat(version2).isPresent();
  }

  @Test
  void resumeDeferredResetsStateToQueuedAndAttemptsToZero() {
    RagIngestionJob job1 = enqueueJob(cohort, UUID.randomUUID().toString(), 1, "https://example.com/1");
    RagIngestionJob job2 = enqueueJob(cohort, UUID.randomUUID().toString(), 1, "https://example.com/2");

    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'RUNNING', attempts = 2 where id in (?, ?)",
        job1.id(),
        job2.id());

    repository.deferNoAi(job1.id());
    repository.deferNoAi(job2.id());

    int resumedCount = repository.resumeDeferred(cohort, 24);
    assertThat(resumedCount).isEqualTo(2);

    List<RagJobState> states = jdbc.queryForList(
        "select state from llm.rag_ingestion_jobs where course_cohort_id = ?",
        RagJobState.class,
        cohort);
    assertThat(states).containsExactly(RagJobState.QUEUED, RagJobState.QUEUED);

    List<Integer> attempts = jdbc.queryForList(
        "select attempts from llm.rag_ingestion_jobs where course_cohort_id = ?",
        Integer.class,
        cohort);
    assertThat(attempts).containsExactly(0, 0);

    // no_ai_result_reported remains true after resume
    assertThat(repository.isNoAiResultReported(job1.id())).isTrue();
    assertThat(repository.isNoAiResultReported(job2.id())).isTrue();
  }

  @Test
  void resumeDeferredSkipsAndExpiresJobsOlderThanTheStagingWindow() {
    RagIngestionJob job = enqueueJob(cohort, contentId, 1, "https://example.com/old");
    jdbc.update(
        "update llm.rag_ingestion_jobs set state = 'RUNNING',"
            + " created_at = now() - interval '48 hours' where id = ?",
        job.id());
    repository.deferNoAi(job.id());

    // La cohorte sigue apareciendo: el worker la visita para expirar la copia vencida.
    assertThat(repository.findCohortsWithDeferredAfter(null, 10)).containsExactly(cohort);
    assertThat(repository.resumeDeferred(cohort, 24)).isZero();

    assertThat(repository.expireDeferred(cohort, 24)).isEqualTo(1);

    RagJobState state = jdbc.queryForObject(
        "select state from llm.rag_ingestion_jobs where id = ?",
        RagJobState.class,
        job.id());
    String lastError = jdbc.queryForObject(
        "select last_error from llm.rag_ingestion_jobs where id = ?", String.class, job.id());
    String url = jdbc.queryForObject(
        "select url from llm.rag_ingestion_jobs where id = ?", String.class, job.id());
    assertThat(state).isEqualTo(RagJobState.DEAD_LETTER);
    assertThat(lastError).isEqualTo("STAGING_EXPIRED");
    assertThat(url).isNull();
  }

  @Test
  void expireDeferredLeavesJobsInsideTheWindowRunnable() {
    RagIngestionJob job = enqueueJob(cohort, contentId, 1, "https://example.com/fresh");
    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());
    repository.deferNoAi(job.id());

    assertThat(repository.expireDeferred(cohort, 24)).isZero();
    assertThat(repository.resumeDeferred(cohort, 24)).isEqualTo(1);

    RagJobState state = jdbc.queryForObject(
        "select state from llm.rag_ingestion_jobs where id = ?",
        RagJobState.class,
        job.id());
    assertThat(state).isEqualTo(RagJobState.QUEUED);
  }

  @Test
  void cancelOpenForCancelsDeferredJob() {
    RagIngestionJob job = enqueueJob(cohort, contentId, 1, "https://example.com/cancel-doc");
    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());
    repository.deferNoAi(job.id());

    int cancelled = repository.cancelOpenFor(cohort, contentId);
    assertThat(cancelled).isEqualTo(1);

    RagJobState state = jdbc.queryForObject(
        "select state from llm.rag_ingestion_jobs where id = ?",
        RagJobState.class,
        job.id());
    assertThat(state).isEqualTo(RagJobState.DEAD_LETTER);

    String url = jdbc.queryForObject(
        "select url from llm.rag_ingestion_jobs where id = ?",
        String.class,
        job.id());
    assertThat(url).isNull();
  }

  @Test
  void cancelOpenForCourseCancelsDeferredJobs() {
    RagIngestionJob job = enqueueJob(cohort, contentId, 1, "https://example.com/course-doc");
    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id = ?", job.id());
    repository.deferNoAi(job.id());

    int cancelled = repository.cancelOpenForCourse(cohort);
    assertThat(cancelled).isEqualTo(1);

    RagJobState state = jdbc.queryForObject(
        "select state from llm.rag_ingestion_jobs where id = ?",
        RagJobState.class,
        job.id());
    assertThat(state).isEqualTo(RagJobState.DEAD_LETTER);
  }

  @Test
  void findCohortsWithDeferredReturnsCohortsWithDeferredJobs() {
    RagIngestionJob job1 = enqueueJob(cohort, contentId, 1, "https://example.com/mat1");
    UUID otherCohort = UUID.randomUUID();
    RagIngestionJob job2 = enqueueJob(otherCohort, UUID.randomUUID().toString(), 1, "https://example.com/mat2");

    jdbc.update("update llm.rag_ingestion_jobs set state = 'RUNNING' where id in (?, ?)", job1.id(), job2.id());
    repository.deferNoAi(job1.id());
    repository.deferNoAi(job2.id());

    List<UUID> cohorts = repository.findCohortsWithDeferredAfter(null, 10);
    assertThat(cohorts).containsExactlyInAnyOrder(cohort, otherCohort);

    List<UUID> firstPage = repository.findCohortsWithDeferredAfter(null, 1);
    List<UUID> secondPage = repository.findCohortsWithDeferredAfter(firstPage.get(0), 1);
    assertThat(firstPage).hasSize(1);
    assertThat(secondPage).hasSize(1).doesNotContainAnyElementsOf(firstPage);
  }

  @Test
  void isNoAiResultReportedReturnsFalseForNonExistentJob() {
    assertThat(repository.isNoAiResultReported(UUID.randomUUID())).isFalse();
  }
}
