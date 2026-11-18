package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialIngestionQueuePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagMaterialIngestionServiceTest {
  private final RagMaterialIngestionQueuePort jobs = mock(RagMaterialIngestionQueuePort.class);
  private final RagMetrics metrics = mock(RagMetrics.class);
  private final RagMaterialPrefetcher prefetcher = mock(RagMaterialPrefetcher.class);
  private final RagMaterialIngestionService service =
      new RagMaterialIngestionService(jobs, metrics, prefetcher);

  @Test
  void delegatesEnqueueAndLookupToTheQueuePort() {
    UUID courseId = UUID.randomUUID();
    UUID jobId = UUID.randomUUID();
    var source = new RagIngestionJob.Source(
        "content", SourceType.LINK, "https://example.test", null, 1, null);
    when(jobs.enqueue(courseId, source, null)).thenReturn(Optional.empty());
    when(jobs.findById(jobId)).thenReturn(Optional.empty());

    assertThat(service.enqueue(courseId, source)).isEmpty();
    assertThat(service.find(jobId)).isEmpty();
    verify(jobs).enqueue(courseId, source, null);
    verify(jobs).findById(jobId);
    verify(prefetcher, never()).prefetchAfterCommit(any());
  }

  @Test
  void recordsADeadLetterRejectionOnTheMetrics() {
    service.recordEventRejection("traceparent");

    verify(metrics).recordEventRejected("traceparent");
  }

  @Test
  void countsAnIgnoredSectionWindowOnTheMetrics() {
    service.recordIgnoredSectionWindow();

    verify(metrics).recordSectionWindowIgnored();
  }

  @Test
  void anEnqueuedMaterialIsPrefetchedWhileItsUrlIsValid() {
    UUID courseId = UUID.randomUUID();
    var source = new RagIngestionJob.Source(
        "content", SourceType.LINK, "https://example.test", null, 1, null);
    RagIngestionJob job =
        new RagIngestionJob(
            new RagIngestionJob.Identity(UUID.randomUUID(), courseId),
            source,
            new RagIngestionJob.Progress(RagJobState.QUEUED, 0, null, null));
    when(jobs.enqueue(courseId, source, null)).thenReturn(Optional.of(job));

    assertThat(service.enqueue(courseId, source)).contains(job);
    verify(prefetcher).prefetchAfterCommit(job);
  }
}
