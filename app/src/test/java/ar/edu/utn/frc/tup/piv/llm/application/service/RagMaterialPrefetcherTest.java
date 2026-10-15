package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class RagMaterialPrefetcherTest {

  private final ObjectDownloadPort download = mock(ObjectDownloadPort.class);
  private final MaterialStagingPort staging = mock(MaterialStagingPort.class);
  private final RagMaterialPrefetcher prefetcher = new RagMaterialPrefetcher(download, staging);

  @AfterEach
  void clearSynchronization() {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  private static RagIngestionJob job(SourceType type, String mediaType, String url) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "m-1", type, url, null, 2, new RagIngestionJob.Correlation("tp", "req"),
            "course-materials/cohorts/x/f.pdf", "a".repeat(64), mediaType, "f.pdf", 10L, null,
            null, null),
        new RagIngestionJob.Progress(RagJobState.QUEUED, 0, null, null));
  }

  @Test
  void withoutATransactionTheMaterialIsDownloadedAndStagedRightAway() {
    byte[] bytes = {1, 2, 3};
    when(download.download("https://storage/obj?sig=1", "tp", "req"))
        .thenReturn(new DownloadedObject(bytes, "hash"));

    prefetcher.prefetchAfterCommit(job(SourceType.FILE, "application/pdf", "https://storage/obj?sig=1"));

    verify(staging).put("m-1-v2", bytes);
  }

  @Test
  void insideATransactionTheDownloadWaitsForTheCommit() {
    byte[] bytes = {1, 2, 3};
    when(download.download(any(), any(), any())).thenReturn(new DownloadedObject(bytes, "hash"));
    TransactionSynchronizationManager.initSynchronization();

    prefetcher.prefetchAfterCommit(job(SourceType.FILE, "application/pdf", "https://storage/obj?sig=1"));

    verifyNoInteractions(download);
    for (TransactionSynchronization synchronization :
        TransactionSynchronizationManager.getSynchronizations()) {
      synchronization.afterCommit();
    }
    verify(staging).put("m-1-v2", bytes);
  }

  @Test
  void aFailedDownloadIsLeftToTheWorker() {
    when(download.download(any(), any(), any()))
        .thenThrow(new ObjectDownloadException("vencida", 403));

    prefetcher.prefetchAfterCommit(job(SourceType.FILE, "application/pdf", "https://storage/obj?sig=1"));

    verify(staging, never()).put(any(), any());
  }

  @Test
  void onlyReferenceFilesArePrefetched() {
    prefetcher.prefetchAfterCommit(job(SourceType.LINK, null, "https://example.test"));
    prefetcher.prefetchAfterCommit(job(SourceType.FILE, null, "/legacy/download"));
    prefetcher.prefetchAfterCommit(job(SourceType.FILE, "application/pdf", null));
    prefetcher.prefetchAfterCommit(job(SourceType.FILE, "application/pdf", " "));

    verifyNoInteractions(download, staging);
  }
}
