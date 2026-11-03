package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.InProcessEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@DisplayName("RagIngestionJobWorker — Modo sin IA y alcance AiCallScope")
class RagIngestionJobWorkerNoAiTest {

  private final UUID cohortId = UUID.randomUUID();
  private RagIngestionWorkerQueuePort jobs;
  private RagMaterialIndexer ingestion;
  private UrlExtractionPort urlExtraction;
  private CourseContentPort courseContent;
  private ObjectDownloadPort objectDownload;
  private MaterialStagingPort staging;
  private VideoTranscriptPort videoTranscript;
  private DocumentExtractionPort documentExtraction;
  private DiagramDetectionPort diagramDetection;
  private OcrPort ocr;
  private RagIngestionFailureReporter failures;
  private RagMetrics metrics;
  private CourseAiModePort modePort;
  private CourseAiGuard guard;
  private Clock clock;

  @BeforeEach
  void setUp() {
    jobs = mock(RagIngestionWorkerQueuePort.class);
    when(jobs.isCurrentClaim(any())).thenReturn(true);
    ingestion = mock(RagMaterialIndexer.class);
    urlExtraction = mock(UrlExtractionPort.class);
    courseContent = mock(CourseContentPort.class);
    objectDownload = mock(ObjectDownloadPort.class);
    staging = mock(MaterialStagingPort.class);
    videoTranscript = mock(VideoTranscriptPort.class);
    documentExtraction = mock(DocumentExtractionPort.class);
    diagramDetection = mock(DiagramDetectionPort.class);
    ocr = mock(OcrPort.class);
    failures = mock(RagIngestionFailureReporter.class);
    org.mockito.Mockito.doAnswer(call -> {
      if (jobs.isCurrentClaim(call.getArgument(0))) {
        call.<Runnable>getArgument(1).run();
      }
      return null;
    }).when(failures).releaseOwned(any(), any());
    metrics = mock(RagMetrics.class);
    modePort = mock(CourseAiModePort.class);
    guard = new CourseAiGuard(modePort);
    clock = Clock.systemUTC();
  }

  private RagIngestionJobWorker createWorker(CourseAiGuard activeGuard) {
    RagIngestionJobWorker.Dependencies dependencies =
        new RagIngestionJobWorker.Dependencies(
            jobs,
            ingestion,
            new RagIngestionJobWorker.Extractors(
                urlExtraction,
                new RagIngestionJobWorker.Extractors.Downloads(courseContent, objectDownload, staging),
                videoTranscript,
                new RagIngestionJobWorker.Extractors.Documents(documentExtraction, diagramDetection, ocr)),
            failures,
            metrics);
    RagIngestionJobWorker.Options options =
        new RagIngestionJobWorker.Options(
            true, 25L * 1024 * 1024, clock, List.of(Duration.ofSeconds(30)), Duration.ofSeconds(30));
    return new RagIngestionJobWorker(
        dependencies, options, activeGuard, Duration.ofMinutes(15), 4);
  }

  @ParameterizedTest
  @EnumSource(value = CourseAiMode.class, names = {"NO_AI", "UNKNOWN"})
  void nonAiCourseDefersJobWithoutExtractingOrIndexing(CourseAiMode mode) {
    when(modePort.modeOf(cohortId)).thenReturn(mode);
    RagIngestionJob job = aLinkJob();
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());

    RagIngestionJobWorker worker = createWorker(guard);
    worker.processNext();

    verify(failures).deferAndReport(job);
    verify(urlExtraction, never()).extractMainText(any());
    verify(ingestion, never()).ingestText(any(), any(), any());
  }

  @Test
  void aiEnabledCourseProcessesJobInsideAiCallScope() {
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.AI_ENABLED);
    RagIngestionJob job = aLinkJob();
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
    when(urlExtraction.extractMainText(job.url())).thenReturn("Texto del enlace");

    AtomicReference<AiCallAttribution> scopeSeen = new AtomicReference<>();
    RagDocument doc = indexed(job);
    when(ingestion.ingestText(any(), any(), any()))
        .thenAnswer(call -> {
          scopeSeen.set(AiCallScope.current());
          return new RagMaterialIndexer.Indexed(doc, job.version());
        });
    when(failures.completeAndReport(any(), any(), anyInt())).thenReturn(true);

    RagIngestionJobWorker worker = createWorker(guard);
    worker.processNext();

    verify(urlExtraction).extractMainText(job.url());
    verify(ingestion).ingestText(any(), any(), any());
    verify(failures).completeAndReport(eq(job), eq(doc), eq(job.version()));

    assertThat(scopeSeen.get()).isNotNull();
    assertThat(scopeSeen.get().domain()).isEqualTo(AiCallDomain.RAG);
    assertThat(scopeSeen.get().courseCohortId()).isEqualTo(cohortId);
  }

  @Test
  void workerWithoutGuardProcessesJobNormally() {
    RagIngestionJob job = aLinkJob();
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
    when(urlExtraction.extractMainText(job.url())).thenReturn("Texto libre");

    RagDocument doc = indexed(job);
    when(ingestion.ingestText(any(), any(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(doc, job.version()));
    when(failures.completeAndReport(any(), any(), anyInt())).thenReturn(true);

    RagIngestionJobWorker worker = createWorker(null);
    worker.processNext();

    verify(failures, never()).deferAndReport(any());
    verify(ingestion).ingestText(any(), any(), any());
  }

  @Test
  void deferredJobKeepsStagedCopyForResume() {
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);
    RagIngestionJob job = aLinkJob();
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
    when(failures.deferAndReport(job)).thenReturn(true);

    createWorker(guard).processNext();

    verify(staging, never()).delete(any());
  }

  @Test
  void jobClosedBeforeDeferReleasesStagedCopy() {
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);
    RagIngestionJob job = aLinkJob();
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
    when(failures.deferAndReport(job)).thenReturn(false);

    createWorker(guard).processNext();

    verify(staging).delete(MaterialStagingPort.key(job.contentId(), job.version()));
  }

  @Test
  void aReclaimedJobDoesNotLetTheOldWorkerDeleteTheNewOwnersStaging() {
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);
    RagIngestionJob job = aLinkJob();
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job), Optional.empty());
    when(jobs.isCurrentClaim(job)).thenReturn(false);
    when(failures.deferAndReport(job)).thenReturn(false);

    createWorker(guard).processNext();

    verify(staging, never()).delete(any());
  }

  private RagDocument indexed(RagIngestionJob job) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohortId, OffsetDateTime.now()),
        new RagDocument.Metadata("doc.pdf", 1, 1, 10, "p", "LINK", job.version(),
            job.contentId()),
        new RagDocument.Lifecycle(true));
  }

  private RagIngestionJob aLinkJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohortId),
        new RagIngestionJob.Source(
            "mat-link-1",
            SourceType.LINK,
            "https://example.org/docs",
            null,
            1,
            new RagIngestionJob.Correlation("trace-1", "req-1"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null, null, null, null, null, null),
        new RagIngestionJob.Progress(
            RagJobState.RUNNING, 0, null, null, OffsetDateTime.now(), OffsetDateTime.now()));
  }

  @Test
  void noAiCourseWithLocalEmbeddingsIndexesInsteadOfDeferring() {
    when(modePort.modeOf(cohortId)).thenReturn(CourseAiMode.NO_AI);
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohortId)).thenReturn(true);
    RagIngestionJob job = aLinkJob();
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
    when(urlExtraction.extractMainText(job.url())).thenReturn("Texto del enlace");
    RagDocument doc = indexed(job);
    when(ingestion.ingestText(any(), any(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(doc, job.version()));
    when(failures.completeAndReport(any(), any(), anyInt())).thenReturn(true);

    createWorker(new CourseAiGuard(modePort, id -> CalibrationPermission.DENIED, inProcess)).processNext();

    verify(failures, never()).deferAndReport(any());
    verify(failures).completeAndReport(eq(job), eq(doc), eq(job.version()));
  }
}
