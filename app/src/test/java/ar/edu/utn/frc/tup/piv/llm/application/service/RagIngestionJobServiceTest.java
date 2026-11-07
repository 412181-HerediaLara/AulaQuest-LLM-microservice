package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionJobQueryPort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagIngestionJobServiceTest {
  private final RagIngestionJobQueryPort repository = mock(RagIngestionJobQueryPort.class);
  private final RagIngestionJobService service = new RagIngestionJobService(repository);

  @Test
  void delegatesJobQueriesAndRetryToThePort() {
    UUID courseId = UUID.randomUUID();
    UUID jobId = UUID.randomUUID();
    when(repository.findByCourseCohortId(courseId)).thenReturn(List.of());
    when(repository.findById(jobId)).thenReturn(Optional.empty());
    when(repository.retryFailed(jobId)).thenReturn(true);

    assertThat(service.findByCourseCohortId(courseId)).isEmpty();
    assertThat(service.findById(jobId)).isEmpty();
    assertThat(service.retryFailed(jobId)).isTrue();
    verify(repository).findByCourseCohortId(courseId);
    verify(repository).findById(jobId);
    verify(repository).retryFailed(jobId);
  }

  private static RagIngestionJob failedJob(SourceType type, String url, SectionContent section) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            UUID.randomUUID().toString(), type, url, null, 1,
            new RagIngestionJob.Correlation("tp", "req")),
        new RagIngestionJob.Progress(RagJobState.FAILED, 1, null, "QUALITY_BELOW_THRESHOLD"),
        section);
  }

  @Test
  void aFailedSectionWithInlineContentCanBeRetriedEvenWithoutUrl() {
    assertThat(RagIngestionJobService.canRetry(
        failedJob(SourceType.SECTION, null, SectionContent.of("<p>x</p>", "HTML")))).isTrue();
  }

  @Test
  void aFailedJobWithNeitherUrlNorInlineContentCannotBeRetried() {
    assertThat(RagIngestionJobService.canRetry(failedJob(SourceType.SECTION, null, null))).isFalse();
    assertThat(RagIngestionJobService.canRetry(failedJob(SourceType.LINK, null, null))).isFalse();
  }
}
