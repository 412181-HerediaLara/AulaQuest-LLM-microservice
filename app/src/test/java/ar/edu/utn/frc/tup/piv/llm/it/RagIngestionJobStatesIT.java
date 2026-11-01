package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Transiciones del estado FAILED de la cola de ingesta (HU #3989, tarea 3996). */
class RagIngestionJobStatesIT extends AbstractIntegrationIT {

  @Autowired RagIngestionJobRepository jobs;

  @BeforeEach
  void clear() {
    jdbc.update("delete from llm.rag_ingestion_jobs");
  }

  private RagIngestionJob enqueue(UUID cohort, String contentId) {
    ownCourse(cohort);
    return jobs.enqueue(
            cohort,
            new RagIngestionJob.Source(
                contentId,
                SourceType.FILE,
                "/download",
                null,
                1,
                new RagIngestionJob.Correlation(null, null)))
        .orElseThrow();
  }

  @Test
  void aFailedJobCanBeRetriedAndGoesBackToQueued() {
    UUID cohort = UUID.randomUUID();
    RagIngestionJob job = enqueue(cohort, "c-1");
    jobs.claimNextQueued();

    jobs.markFailed(job.id(), 1, "quality_below_threshold");
    assertThat(jobs.findById(job.id()).orElseThrow().state()).isEqualTo(RagJobState.FAILED);

    assertThat(jobs.retryFailed(job.id())).isTrue();
    RagIngestionJob retried = jobs.findById(job.id()).orElseThrow();
    assertThat(retried.state()).isEqualTo(RagJobState.QUEUED);
    assertThat(retried.attempts()).isZero();
  }

  @Test
  void retryFailedIsIdempotentForANonFailedJob() {
    UUID cohort = UUID.randomUUID();
    RagIngestionJob job = enqueue(cohort, "c-2");

    assertThat(jobs.retryFailed(job.id())).isFalse();
    assertThat(jobs.findById(job.id()).orElseThrow().state()).isEqualTo(RagJobState.QUEUED);
  }

  @Test
  void countsActionableJobsByStateWithoutCountingTerminalOnes() {
    UUID cohort = UUID.randomUUID();
    RagIngestionJob toFail = enqueue(cohort, "c-4");
    jobs.claimNextQueued();
    jobs.markFailed(toFail.id(), 1, "quality_below_threshold");
    RagIngestionJob queued = enqueue(cohort, "c-3");

    assertThat(jobs.countJobsByState())
        .containsEntry(RagJobState.QUEUED, 1L)
        .containsEntry(RagJobState.FAILED, 1L)
        .doesNotContainKey(RagJobState.RUNNING)
        .doesNotContainKey(RagJobState.SUCCEEDED)
        .doesNotContainKey(RagJobState.DEAD_LETTER);
    assertThat(jobs.findById(queued.id()).orElseThrow().state()).isEqualTo(RagJobState.QUEUED);
  }
}
