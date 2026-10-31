package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionJobQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class RagMaterialPrefetcherTest {

  private static final String URL = "https://storage/obj?sig=1";

  private final ObjectDownloadPort download = mock(ObjectDownloadPort.class);
  private final MaterialStagingPort staging = mock(MaterialStagingPort.class);
  private final RagIngestionJobQueryPort jobs = mock(RagIngestionJobQueryPort.class);
  private final List<Runnable> scheduled = new ArrayList<>();
  private final RagMaterialPrefetcher prefetcher =
      new RagMaterialPrefetcher(download, staging, jobs, scheduled::add);

  @BeforeEach
  void stagingHasRoom() {
    when(staging.accepts(anyLong())).thenReturn(true);
  }

  @AfterEach
  void clearSynchronization() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  private static RagIngestionJob job(SourceType type, String mediaType, String url) {
    return job(UUID.randomUUID(), type, mediaType, url, RagJobState.QUEUED);
  }

  private static RagIngestionJob job(
      UUID id, SourceType type, String mediaType, String url, RagJobState state) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(id, UUID.randomUUID()),
        new RagIngestionJob.Source(
            "m-1", type, url, null, 2, new RagIngestionJob.Correlation("tp", "req"),
            "course-materials/cohorts/x/f.pdf", "a".repeat(64), mediaType, "f.pdf", 10L, null,
            null, null, null, null, null, null, null),
        new RagIngestionJob.Progress(state, 0, null, null));
  }

  /** Encola un trabajo cuyo estado en la base va pasando por {@code states}. */
  private RagIngestionJob queuedJob(RagJobState... states) {
    UUID id = UUID.randomUUID();
    RagIngestionJob queued = job(id, SourceType.FILE, "application/pdf", URL, RagJobState.QUEUED);
    List<Optional<RagIngestionJob>> answers = new ArrayList<>();
    for (RagJobState state : states) {
      answers.add(Optional.of(job(id, SourceType.FILE, "application/pdf", URL, state)));
    }
    when(jobs.findById(id))
        .thenReturn(answers.get(0), answers.subList(1, answers.size()).toArray(Optional[]::new));
    return queued;
  }

  private void runScheduled() {
    scheduled.forEach(Runnable::run);
    scheduled.clear();
  }

  @Test
  void theDownloadRunsOutsideTheKafkaConsumerThread() {
    byte[] bytes = {1, 2, 3};
    when(download.download(URL, "tp", "req")).thenReturn(new DownloadedObject(bytes, "hash"));
    RagIngestionJob job = queuedJob(RagJobState.QUEUED, RagJobState.QUEUED);

    prefetcher.prefetchAfterCommit(job);

    verifyNoInteractions(download);
    assertThat(scheduled).hasSize(1);
    runScheduled();
    verify(staging).put("m-1-v2", bytes);
    verify(staging, never()).delete(any());
  }

  @Test
  void insideATransactionTheDownloadWaitsForTheCommit() {
    byte[] bytes = {1, 2, 3};
    when(download.download(any(), any(), any())).thenReturn(new DownloadedObject(bytes, "hash"));
    RagIngestionJob job = queuedJob(RagJobState.QUEUED, RagJobState.RUNNING);
    TransactionSynchronizationManager.initSynchronization();

    prefetcher.prefetchAfterCommit(job);

    assertThat(scheduled).isEmpty();
    for (TransactionSynchronization synchronization :
        TransactionSynchronizationManager.getSynchronizations()) {
      synchronization.afterCommit();
    }
    runScheduled();
    verify(staging).put("m-1-v2", bytes);
    verify(staging, never()).delete(any());
  }

  @Test
  void aJobTheWorkerAlreadyTookIsNotDownloadedAgain() {
    RagIngestionJob job = queuedJob(RagJobState.RUNNING);

    prefetcher.prefetchAfterCommit(job);
    runScheduled();

    verifyNoInteractions(download, staging);
  }

  @Test
  void aCopyStagedAfterTheWorkerClosedTheJobIsDeleted() {
    byte[] bytes = {1, 2, 3};
    when(download.download(any(), any(), any())).thenReturn(new DownloadedObject(bytes, "hash"));
    RagIngestionJob job = queuedJob(RagJobState.QUEUED, RagJobState.SUCCEEDED);

    prefetcher.prefetchAfterCommit(job);
    runScheduled();

    verify(staging).put("m-1-v2", bytes);
    verify(staging).delete("m-1-v2");
  }

  @Test
  void aCopyOfAJobThatDisappearedIsDeleted() {
    byte[] bytes = {1, 2, 3};
    when(download.download(any(), any(), any())).thenReturn(new DownloadedObject(bytes, "hash"));
    RagIngestionJob job = job(SourceType.FILE, "application/pdf", URL);
    when(jobs.findById(job.id()))
        .thenReturn(Optional.of(job), Optional.empty());

    prefetcher.prefetchAfterCommit(job);
    runScheduled();

    verify(staging).delete("m-1-v2");
  }

  @Test
  void nothingIsDownloadedWhenTheStagingCannotKeepTheCopy() {
    when(staging.accepts(10L)).thenReturn(false);
    RagIngestionJob job = queuedJob(RagJobState.QUEUED);

    prefetcher.prefetchAfterCommit(job);
    runScheduled();

    verifyNoInteractions(download);
    verify(staging, never()).put(any(), any());
  }

  @Test
  void aFailedDownloadIsLeftToTheWorker() {
    when(download.download(any(), any(), any()))
        .thenThrow(new ObjectDownloadException("vencida", 403));
    RagIngestionJob job = queuedJob(RagJobState.QUEUED);

    prefetcher.prefetchAfterCommit(job);
    runScheduled();

    verify(staging, never()).put(any(), any());
  }

  @Test
  void onlyReferenceFilesArePrefetched() {
    prefetcher.prefetchAfterCommit(job(SourceType.LINK, null, "https://example.test"));
    prefetcher.prefetchAfterCommit(job(SourceType.FILE, null, "/legacy/download"));
    prefetcher.prefetchAfterCommit(job(SourceType.FILE, "application/pdf", null));
    prefetcher.prefetchAfterCommit(job(SourceType.FILE, "application/pdf", " "));

    assertThat(scheduled).isEmpty();
    verify(staging, never()).put(any(), any());
    verifyNoInteractions(download, jobs);
  }

  @Test
  void aBurstBeyondTheBoundedQueueIsDroppedWithoutBlockingTheConsumer() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    when(jobs.findById(any())).thenAnswer(invocation -> {
      release.await(10, TimeUnit.SECONDS);
      return Optional.empty();
    });
    RagMaterialPrefetcher bounded = new RagMaterialPrefetcher(download, staging, jobs);

    assertThatCode(() -> {
      for (int i = 0; i < 40; i++) {
        bounded.prefetchAfterCommit(job(SourceType.FILE, "application/pdf", URL));
      }
    }).doesNotThrowAnyException();

    release.countDown();
    verify(jobs, timeout(5_000).atLeast(2)).findById(any());
    verifyNoInteractions(download);
  }
}
