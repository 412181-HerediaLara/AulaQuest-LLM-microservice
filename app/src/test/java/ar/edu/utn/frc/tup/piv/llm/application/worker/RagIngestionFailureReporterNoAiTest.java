package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexedPayload;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

@DisplayName("RagIngestionFailureReporter â€” Modo sin IA y no_ai_result_reported")
class RagIngestionFailureReporterNoAiTest {

  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final String REQUEST_ID = "req-no-ai";

  private final UUID cohort = UUID.randomUUID();
  private RagIngestionFailurePort failurePort;
  private RagIngestionWorkerQueuePort queuePort;
  private KafkaEventProducer eventProducer;
  private RagMetrics metrics;
  private RagIngestionFailureReporter reporter;
  private List<String> traceparentsSeen;
  private List<String> requestIdsSeen;

  @BeforeEach
  void setUp() {
    failurePort = mock(RagIngestionFailurePort.class);
    queuePort = mock(RagIngestionWorkerQueuePort.class);
    when(queuePort.lockClaim(any())).thenReturn(true);
    eventProducer = mock(KafkaEventProducer.class);
    metrics = mock(RagMetrics.class);
    reporter = new RagIngestionFailureReporter(failurePort, eventProducer, metrics, queuePort);

    when(failurePort.markDeadLetter(any(), anyInt(), any())).thenReturn(true);
    when(failurePort.markFailed(any(), anyInt(), any())).thenReturn(true);
    when(failurePort.markSucceeded(any(), any())).thenReturn(true);
    when(queuePort.deferNoAi(any())).thenReturn(true);

    traceparentsSeen = new ArrayList<>();
    requestIdsSeen = new ArrayList<>();
    when(eventProducer.enqueueResultForCourse(any(), any(), any(), any(), any()))
        .thenAnswer(
            call -> {
              traceparentsSeen.add(MDC.get(TraceContext.TRACEPARENT_MDC_KEY));
              requestIdsSeen.add(MDC.get(TraceContext.REQUEST_ID_MDC_KEY));
              return true;
            });
  }

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  @Test
  void activationIsSkippedWhenClaimIsLost() {
    when(queuePort.lockClaim(any())).thenReturn(false);
    java.util.concurrent.atomic.AtomicBoolean invoked = new java.util.concurrent.atomic.AtomicBoolean();

    assertThat(reporter.activateOwned(aReferenceJob(), () -> {
      invoked.set(true);
      return null;
    })).isEmpty();
    assertThat(invoked).isFalse();
  }

  @Test
  void deferAndReportPublishesMaterialIndexedWithZeroChunks() {
    RagIngestionJob job = aReferenceJob();

    assertThat(reporter.deferAndReport(job)).isTrue();
    verify(queuePort).deferNoAi(job.id());

    ArgumentCaptor<MaterialIndexedPayload> payloadCaptor =
        ArgumentCaptor.forClass(MaterialIndexedPayload.class);
    verify(eventProducer)
        .enqueueResultForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(job.contentId()),
            eq(RagIngestionJobWorker.MATERIAL_INDEXED),
            payloadCaptor.capture(), any());

    MaterialIndexedPayload payload = payloadCaptor.getValue();
    assertThat(payload.materialId()).isEqualTo(job.contentId());
    assertThat(payload.version()).isEqualTo(job.version());
    assertThat(payload.courseCohortId()).isEqualTo(job.courseCohortId());
    assertThat(payload.chunkCount()).isZero();

    assertThat(traceparentsSeen).containsExactly(TRACEPARENT);
    assertThat(requestIdsSeen).containsExactly(REQUEST_ID);
    verify(metrics).recordMaterialResult("indexed", null);
  }

  @Test
  void deferAndReportDoesNotPublishForLegacyJobsWithoutMediaType() {
    RagIngestionJob legacyJob = aLegacyJob();

    assertThat(reporter.deferAndReport(legacyJob)).isTrue();
    verify(queuePort).deferNoAi(legacyJob.id());
    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void deferAndReportReturnsFalseWhenDeferFails() {
    RagIngestionJob job = aReferenceJob();
    when(queuePort.deferNoAi(job.id())).thenReturn(false);

    assertThat(reporter.deferAndReport(job)).isFalse();
    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void completeAndReportSuppressesEventWhenNoAiResultReportedIsTrue() {
    RagIngestionJob job = aReferenceJob();
    RagDocument document = indexed(job, 5);
    when(queuePort.isNoAiResultReported(job.id())).thenReturn(true);

    assertThat(reporter.completeAndReport(job, document, job.version())).isTrue();
    verify(failurePort).markSucceeded(job.id(), document.id());
    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void reportFailedSuppressesEventWhenNoAiResultReportedIsTrue() {
    RagIngestionJob job = aReferenceJob();
    when(queuePort.isNoAiResultReported(job.id())).thenReturn(true);

    reporter.reportFailed(job, 1, "403 Forbidden", "OBJECT_ACCESS_DENIED");
    verify(failurePort).markFailed(job.id(), 1, "403 Forbidden");
    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void discardAndReportSuppressesEventWhenNoAiResultReportedIsTrue() {
    RagIngestionJob job = aReferenceJob();
    when(queuePort.isNoAiResultReported(job.id())).thenReturn(true);

    reporter.discardAndReport(job, 1, "permanent failure", "PROCESSING_ERROR");
    verify(failurePort).markDeadLetter(job.id(), 1, "permanent failure");
    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void recoverAndReportSuppressesEventWhenNoAiResultReportedIsTrue() {
    RagIngestionJob job = aReferenceJob();
    when(failurePort.recoverStaleRunning(any(), anyInt(), any()))
        .thenReturn(new RagIngestionFailurePort.RecoveredJobs(List.of(job), List.of()));
    when(queuePort.isNoAiResultReported(job.id())).thenReturn(true);

    List<RagIngestionJob> recovered =
        reporter.recoverAndReport(OffsetDateTime.now(), 4, Duration.ofSeconds(30), "PROCESSING_ERROR");

    assertThat(recovered).containsExactly(job);
    verify(eventProducer, never()).enqueueResultForCourse(any(), any(), any(), any(), any());
  }

  private RagIngestionJob aReferenceJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            "mat-ref-1",
            SourceType.FILE,
            "https://storage.example/doc.pdf",
            null,
            2,
            new RagIngestionJob.Correlation(TRACEPARENT, REQUEST_ID),
            "ref-obj",
            "sha-123",
            "application/pdf",
            "doc.pdf",
            1024L,
            null,
            null,
            null, null, null, null, null, null),
        new RagIngestionJob.Progress(
            RagJobState.RUNNING, 0, null, null, OffsetDateTime.now(), OffsetDateTime.now()));
  }

  private RagIngestionJob aLegacyJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            "mat-legacy-1",
            SourceType.FILE,
            "https://storage.example/legacy.pdf",
            null,
            1,
            new RagIngestionJob.Correlation(TRACEPARENT, REQUEST_ID),
            null,
            null,
            null, // sin media_type
            null,
            null,
            null,
            null,
            null, null, null, null, null, null),
        new RagIngestionJob.Progress(
            RagJobState.RUNNING, 0, null, null, OffsetDateTime.now(), OffsetDateTime.now()));
  }

  private RagDocument indexed(RagIngestionJob job, int chunks) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("f.pdf", 1, 1, chunks, "p", "FILE", job.version(),
            job.contentId()),
        new RagDocument.Lifecycle(true));
  }
}
