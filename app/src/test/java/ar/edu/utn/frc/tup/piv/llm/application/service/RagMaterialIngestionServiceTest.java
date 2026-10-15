package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialIngestionQueuePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagMaterialIngestionServiceTest {
  private final RagMaterialIngestionQueuePort jobs = mock(RagMaterialIngestionQueuePort.class);
  private final RagMetrics metrics = mock(RagMetrics.class);
  private final RagMaterialIngestionService service = new RagMaterialIngestionService(jobs, metrics);

  @Test
  void delegatesEnqueueAndLookupToTheQueuePort() {
    UUID courseId = UUID.randomUUID();
    UUID jobId = UUID.randomUUID();
    var source = new RagIngestionJob.Source(
        "content", SourceType.LINK, "https://example.test", null, 1, null);
    when(jobs.enqueue(courseId, source)).thenReturn(Optional.empty());
    when(jobs.findById(jobId)).thenReturn(Optional.empty());

    assertThat(service.enqueue(courseId, source)).isEmpty();
    assertThat(service.find(jobId)).isEmpty();
    verify(jobs).enqueue(courseId, source);
    verify(jobs).findById(jobId);
  }
}
