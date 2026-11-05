package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlNestingTooDeepException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryFile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositorySnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;

class RagIngestionJobWorkerTest {
  /** Instante fijo: hace determinista el cálculo del próximo intento. */
  private static final Instant NOW = Instant.parse("2026-10-03T12:00:00Z");

  /** El mismo instante en el huso que usa el worker. */
  private static final OffsetDateTime NOW_UTC = NOW.atOffset(ZoneOffset.UTC);

  /** Backoff de la US #4446: 30 s, 2 min y 5 min. */
  private static final List<Duration> BACKOFF =
      List.of(Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofSeconds(300));

  private final UUID cohort = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private RagIngestionJobRepository jobs;
  private RagMaterialIndexer ingestion;
  private UrlExtractionPort urlExtraction;
  private CourseContentPort courseContent;
  private ObjectDownloadPort objectDownload;
  private VideoTranscriptPort videoTranscript;
  private DocumentExtractionPort documentExtraction;
  private MarkdownExtractionPort markdownExtraction;
  private HtmlDocumentExtractionPort htmlExtraction;
  private RepositoryExtractionPort repositoryExtraction;
  private final DiagramDetectionPort diagramDetection = mock(DiagramDetectionPort.class);
  private final OcrPort ocr = mock(OcrPort.class);
  private final MaterialStagingPort staging = mock(MaterialStagingPort.class);
  private RagIngestionFailureReporter failures;
  private RagMetrics metrics;
  private Clock clock;
  private RagIngestionJobWorker worker;

  @BeforeEach
  void setUp() {
    jobs = mock(RagIngestionJobRepository.class);
    when(jobs.isCurrentClaim(any())).thenReturn(true);
    ingestion = mock(RagMaterialIndexer.class);
    urlExtraction = mock(UrlExtractionPort.class);
    courseContent = mock(CourseContentPort.class);
    objectDownload = mock(ObjectDownloadPort.class);
    videoTranscript = mock(VideoTranscriptPort.class);
    documentExtraction = mock(DocumentExtractionPort.class);
    markdownExtraction = mock(MarkdownExtractionPort.class);
    htmlExtraction = mock(HtmlDocumentExtractionPort.class);
    repositoryExtraction = mock(RepositoryExtractionPort.class);
    failures = mock(RagIngestionFailureReporter.class);
    metrics = new RagMetrics();
    doAnswer(call -> {
      RagIngestionJob claimed = call.getArgument(0);
      if (jobs.isCurrentClaim(claimed)) {
        call.<Runnable>getArgument(1).run();
      }
      return null;
    }).when(failures).releaseOwned(any(), any());
    when(failures.requeueOwned(any(), anyInt(), any(), any())).thenReturn(true);
    when(failures.completeAndReport(any(), any(), anyInt())).thenReturn(true);
    clock = Clock.fixed(NOW, ZoneOffset.UTC);
    worker = newWorker(true);
  }

  private RagIngestionJobWorker newWorker(boolean videoEnabled) {
    return newWorker(videoEnabled, BACKOFF);
  }

  private RagIngestionJobWorker newWorker(boolean videoEnabled, List<Duration> backoff) {
    return new RagIngestionJobWorker(
        dependencies(),
        options(videoEnabled, backoff),
        Duration.ofMinutes(15),
        4);
  }

  /** @return el worker con la guarda de IA inyectada, para probar el diferimiento */
  private RagIngestionJobWorker newWorkerWithGuard(CourseAiGuard guard) {
    return new RagIngestionJobWorker(
        dependencies(),
        options(true, BACKOFF),
        guard,
        Duration.ofMinutes(15),
        4);
  }

  /** @return un worker sin extractor HTML, como el constructor de compatibilidad */
  private RagIngestionJobWorker newWorkerWithoutHtml() {
    return new RagIngestionJobWorker(
        dependenciesWithoutHtml(),
        options(true, BACKOFF),
        Duration.ofMinutes(15),
        4);
  }

  private RagIngestionJobWorker.Dependencies dependencies() {
    return new RagIngestionJobWorker.Dependencies(
        jobs,
        ingestion,
        new RagIngestionJobWorker.Extractors(
            urlExtraction,
            new RagIngestionJobWorker.Extractors.Downloads(
                courseContent, objectDownload, staging, id -> java.util.Optional.of(organization)),
            videoTranscript,
            new RagIngestionJobWorker.Extractors.Documents(
                documentExtraction, diagramDetection, ocr, markdownExtraction,
                htmlExtraction),
            repositoryExtraction),
        failures,
        metrics);
  }

  private RagIngestionJobWorker.Dependencies dependenciesWithoutHtml() {
    return new RagIngestionJobWorker.Dependencies(
        jobs,
        ingestion,
        new RagIngestionJobWorker.Extractors(
            urlExtraction,
            new RagIngestionJobWorker.Extractors.Downloads(
                courseContent, objectDownload, staging, id -> java.util.Optional.of(organization)),
            videoTranscript,
            new RagIngestionJobWorker.Extractors.Documents(
                documentExtraction, diagramDetection, ocr),
            repositoryExtraction),
        failures,
        metrics);
  }

  private RagIngestionJobWorker.Options options(boolean videoEnabled, List<Duration> backoff) {
    return new RagIngestionJobWorker.Options(
        videoEnabled, 25L * 1024 * 1024, clock, backoff, Duration.ofSeconds(30));
  }

  @Test
  void lostClaimSkipsActivationAndCompletion() {
    var activation = mock(ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService.class);
    var deps = dependencies();
    worker = new RagIngestionJobWorker(
        new RagIngestionJobWorker.Dependencies(
            jobs, ingestion, deps.extractors(), failures,
            new RagIngestionJobWorker.Lifecycle(metrics, activation)),
        options(true, BACKOFF), Duration.ofMinutes(15), 4);
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("text");
    RagDocument inactive = new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("f", 1, 1, 1, "p"), new RagDocument.Lifecycle(false));
    when(ingestion.ingestText(eq(job), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(inactive, 1));
    when(failures.activateOwned(eq(job), any())).thenReturn(Optional.empty());

    worker.processNext();

    verify(activation, never()).activate(any(), any());
    verify(failures, never()).completeAndReport(any(), any(), anyInt());
  }

  @Test
  void tabularQualityFailureReachesThePublishedDiagnostic() {
    var producer = mock(ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer.class);
    failures = new RagIngestionFailureReporter(jobs, producer, metrics);
    when(jobs.recoverStaleRunning(any(), anyInt(), any())).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort.RecoveredJobs(
            List.of(), List.of()));
    worker = newWorker(true);
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(jobs.markFailed(any(), anyInt(), any())).thenReturn(true);
    when(urlExtraction.extractMainText("https://x")).thenReturn("text");
    var report = new ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport(
        null, cohort, "c1", 1, 1, 0, 0, 1, 10, false, null);
    when(ingestion.ingestText(any(), anyList(), any())).thenThrow(
        new ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException(
            report, List.of("TABULAR_DATA_NO_TEXT")));

    worker.processNext();

    var payload = ArgumentCaptor.forClass(
        ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexingFailedPayload.class);
    verify(producer).enqueueResultForCourse(any(), any(), any(), payload.capture(), any());
    assertThat(payload.getValue().subReason()).isEqualTo("TABULAR_DATA_NO_TEXT");
    assertThat(payload.getValue().humanHint()).isNotBlank();
  }

  @Test
  void spaFailureReachesThePublishedDiagnostic() {
    var producer = mock(ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer.class);
    failures = new RagIngestionFailureReporter(jobs, producer, metrics);
    when(jobs.recoverStaleRunning(any(), anyInt(), any())).thenReturn(
        new ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort.RecoveredJobs(
            List.of(), List.of()));
    worker = newWorker(true);
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(jobs.markDeadLetter(any(), anyInt(), any())).thenReturn(true);
    when(urlExtraction.extractMainText("https://x")).thenThrow(
        new HtmlExtractionException("https://x", 200,
            new IllegalStateException("SPA_REQUIRES_JAVASCRIPT: no static content")));

    worker.processNext();

    var payload = ArgumentCaptor.forClass(
        ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexingFailedPayload.class);
    verify(producer).enqueueResultForCourse(any(), any(), any(), payload.capture(), any());
    assertThat(payload.getValue().subReason()).isEqualTo("SPA_REQUIRES_JAVASCRIPT");
    assertThat(payload.getValue().humanHint()).isNotBlank();
  }

  @Test
  void aWorkerWithNoBackoffConfiguredRefusesToStart() {
    // Sin la guarda del constructor, backoffFor() indexaría una lista vacía en el
    // primer reintento: revienta con el job ya RUNNING y la ingesta a medias.
    assertThatThrownBy(() -> newWorker(true, List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ingestion-backoff-ms");
  }

  private RagIngestionJob job(SourceType type, String url, String transcriptUrl, int version) {
    return job(type, url, transcriptUrl, version, 0);
  }

  private RagIngestionJob job(
      SourceType type, String url, String transcriptUrl, int version, int attempts) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            "c1", type, url, transcriptUrl, version, new RagIngestionJob.Correlation("tp", "req")),
        new RagIngestionJob.Progress(RagJobState.RUNNING, attempts, null, null));
  }

  /** @return un trabajo FILE con el descriptor de referencia del contrato */
  private RagIngestionJob fileJob(String url, int version) {
    return fileJob(url, version, 0);
  }

  /** @return un trabajo FILE de referencia que ya consumió {@code attempts} intentos */
  private RagIngestionJob fileJob(String url, int version, int attempts) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            "c1", SourceType.FILE, url, null, version,
            new RagIngestionJob.Correlation("tp", "req"),
            "course-materials/cohorts/x/f.pdf", DECLARED_HASH, "application/pdf", "f.pdf",
            1024L, null, null, null, null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, attempts, null, null));
  }

  /** @return un trabajo FILE de referencia con el tipo y nombre declarados */
  private RagIngestionJob fileJob(String url, String mediaType, String fileName) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            "c1", SourceType.FILE, url, null, 1,
            new RagIngestionJob.Correlation("tp", "req"),
            "course-materials/cohorts/x/" + fileName, DECLARED_HASH, mediaType, fileName,
            1024L, null, null, null, null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
  }

  /** Huella declarada en el descriptor de {@link #fileJob}. */
  private static final String DECLARED_HASH = "a".repeat(64);

  /** @return lo que devuelve el almacenamiento cuando la huella coincide */
  private static DownloadedObject stored(byte[] bytes) {
    return new DownloadedObject(bytes, DECLARED_HASH);
  }

  /** @return el instante exacto al que el worker reprogramó el trabajo. */
  private OffsetDateTime capturedNextAttemptAt() {
    ArgumentCaptor<OffsetDateTime> captor = ArgumentCaptor.forClass(OffsetDateTime.class);
    verify(failures).requeueOwned(any(), anyInt(), captor.capture(), any());
    return captor.getValue();
  }

  private RagDocument document() {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("f", 1, 1, 1, "p"),
        new RagDocument.Lifecycle(true));
  }

  private void onlyOneJob(RagIngestionJob job) {
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job), Optional.empty());
  }

  @Test
  void processesARepositoryJobEndToEnd() {
    RagIngestionJob job = new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            "c1", SourceType.REPOSITORY, "https://github.com/utn-frc/apuntes", null, 1,
            new RagIngestionJob.Correlation("tp", "req"),
            null, null, null, "apuntes", null, null, null, null,
            "main", "docs/02-arquitectura", "CC-BY-4.0", null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
    onlyOneJob(job);
    ExtractedPage page = ExtractedPage.deRepositorio(
        1, "Arquitectura\n\nTexto suficiente para indexar.", "docs/02-arquitectura/01-intro.md",
        "sha");
    RepositorySnapshot snapshot = new RepositorySnapshot(
        "sha", "https://github.com/utn-frc/apuntes/tree/main/docs/02-arquitectura", "CC-BY-4.0",
        List.of(page),
        List.of(new RepositoryFile(
            "docs/02-arquitectura/01-intro.md", "blob", "text/markdown", 10, null)));
    when(repositoryExtraction.extract(
        "https://github.com/utn-frc/apuntes", "main", "docs/02-arquitectura",
        RepositoryLimits.DEFAULTS)).thenReturn(snapshot);
    RagDocument indexed = document();
    when(ingestion.ingestText(eq(job), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(indexed, 1));

    worker.processNext();

    verify(ingestion).ingestText(job, List.of(page), null);
    verify(failures).completeAndReport(job, indexed, 1);
  }

  @Test
  void uploaderIsNotChargedAsTheCallUser() {
    UUID userId = UUID.randomUUID();
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            "c1", SourceType.LINK, "https://x", null, 1,
            new RagIngestionJob.Correlation("tp", "req"),
            null, null, null, null, null, null, null, null, null, null, null, null, userId);
    RagIngestionJob job =
        new RagIngestionJob(
            new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
            source,
            new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto principal");
    AtomicReference<AiCallAttribution> seenScope = new AtomicReference<>();
    when(ingestion.ingestText(eq(job), anyList(), any()))
        .thenAnswer(inv -> {
          seenScope.set(AiCallScope.current());
          return new RagMaterialIndexer.Indexed(document(), 1);
        });

    worker.processNext();

    assertThat(seenScope.get()).isNotNull();
    assertThat(seenScope.get().domain()).isEqualTo(AiCallDomain.RAG);
    assertThat(seenScope.get().courseCohortId()).isEqualTo(cohort);
    assertThat(seenScope.get().userId()).isNull();
  }

  @Test
  void processesALinkJobEndToEnd() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto principal");
    RagDocument indexed = document();
    when(ingestion.ingestText(eq(job), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(indexed, 1));

    worker.processNext();

    verify(ingestion).ingestText(job, List.of(new ExtractedPage(1, "texto principal")), null);
    verify(failures).completeAndReport(job, indexed, 1);
  }

  @Test
  void aJobWithoutCorrelationIndexesWithoutTouchingTheMdc() {
    RagIngestionJob job =
        new RagIngestionJob(
            new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
            new RagIngestionJob.Source(
                "c1", SourceType.LINK, "https://x", null, 1,
                new RagIngestionJob.Correlation(null, null)),
            new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto");
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(failures).completeAndReport(eq(job), any(), eq(1));
  }

  @Test
  void aShadowIndexedVersionRaisesTheUnactivatedAlert() {
    metrics = mock(RagMetrics.class);
    worker = newWorker(true);
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto");
    RagDocument inactive =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("f", 1, 1, 1, "p"),
            new RagDocument.Lifecycle(false));
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(inactive, 1));

    worker.processNext();

    verify(metrics).recordUnactivatedIndexAlert();
  }

  @Test
  void aVideoWithoutTranscriptUrlFallsBackToTheCaptionsProvider() {
    RagIngestionJob job = job(SourceType.VIDEO, "https://youtu.be/x", "  ", 1);
    onlyOneJob(job);
    when(videoTranscript.extractTranscript("https://youtu.be/x", null)).thenReturn("minuta");
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(videoTranscript).extractTranscript("https://youtu.be/x", null);
    verify(courseContent, never()).downloadTranscript(any(), any(), any(), any());
  }

  @Test
  void aJobClosedWhileIndexingRecordsNoSuccess() {
    // Retirado mientras se indexaba: el reporter no cierra el trabajo ni publica.
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto principal");
    when(ingestion.ingestText(eq(job), anyList(), any())).thenReturn(new RagMaterialIndexer.Indexed(document(), 1));
    when(failures.completeAndReport(any(), any(), anyInt())).thenReturn(false);

    worker.processNext();

    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
    verify(failures, never()).reportFailed(any(), anyInt(), any(), any());
  }

  @Test
  void aCourseThatLosesAiMidJobIsDeferredInsteadOfDiscarded() {
    // S05/S06: la cohorte cambió de modo mientras se indexaba. Es configuración,
    // no un fallo del material: se difiere como un material recibido sin IA.
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    CourseAiGuard guard = mock(CourseAiGuard.class);
    when(guard.allowsRag(cohort)).thenReturn(true);
    worker = newWorkerWithGuard(guard);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto");
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenThrow(new CourseAiDisabledException(cohort, AiCallDomain.RAG));
    when(failures.deferAndReport(job)).thenReturn(true);

    worker.processNext();

    verify(failures).deferAndReport(job);
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
    verify(failures, never()).reportFailed(any(), anyInt(), any(), any());
    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    // La copia del staging se conserva: el trabajo se reanuda.
    verify(staging, never()).delete(any());
  }

  @Test
  void aQualityRejectionLeavesTheJobInFailedForRetry() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto");
    var report =
        new ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport(
            UUID.randomUUID(), cohort, "c1", 1, 1, 1.0, 0.0, 0, 100, false, null);
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenThrow(
            new ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException(
                report, java.util.List.of("MIN_CHARS_PER_PAGE")));

    worker.processNext();

    verify(failures).reportFailed(eq(job), anyInt(), any(), any());
    verify(jobs, never()).markDeadLetter(any(), anyInt(), any());
  }

  @Test
  void processesAFileJobDownloadingByPresignedUrl() throws Exception {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7 contenido".getBytes();
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(pdf));
    when(documentExtraction.extractTextWithPages(pdf))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, "pagina")), "pagina"));
    when(ingestion.ingestText(any(), anyList(), any())).thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(objectDownload).download("https://storage/obj?sig=1", "tp", "req");
    verify(courseContent, never()).downloadDocument(any(), any(), any(), any());
    verify(failures).completeAndReport(any(), any(), anyInt());
  }

  @Test
  void aDownloadWhoseHashDiffersFromTheDescriptorIsAHashMismatchAndIndexesNothing()
      throws Exception {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7 contenido cambiado".getBytes();
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req"))
        .thenReturn(new DownloadedObject(pdf, "b".repeat(64)));

    worker.processNext();

    verify(failures).discardAndReport(eq(job), eq(1), any(), eq("HASH_MISMATCH"));
    verify(documentExtraction, never()).extractTextWithPages(any());
    verify(ingestion, never()).ingestText(any(), anyList(), any());
    verify(failures, never()).completeAndReport(any(), any(), anyInt());
  }

  @Test
  void theHashComparisonIgnoresTheCaseOfTheDeclaredValue() throws Exception {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7 contenido".getBytes();
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req"))
        .thenReturn(new DownloadedObject(pdf, DECLARED_HASH.toUpperCase(java.util.Locale.ROOT)));
    when(documentExtraction.extractTextWithPages(pdf))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, "pagina")), "pagina"));
    when(ingestion.ingestText(any(), anyList(), any())).thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(failures).completeAndReport(any(), any(), anyInt());
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
  }

  @Test
  void aMissingObjectIsRetriedWithTheBackoffAndEndsAsObjectNotFound() {
    // 404 / NoSuchKey: transitorio con 30 s, 2 min y 5 min (reloj fijo, sin
    // sleeps); el cuarto intento agota y va a Dead-Letter con OBJECT_NOT_FOUND.
    when(objectDownload.download(any(), any(), any()))
        .thenThrow(new ObjectDownloadException("El almacenamiento rechazó la descarga", 404));
    List<Duration> waits = List.of(Duration.ofSeconds(30), Duration.ofMinutes(2),
        Duration.ofMinutes(5));
    for (int attempts = 0; attempts < waits.size(); attempts++) {
      org.mockito.Mockito.clearInvocations(jobs, failures);
      RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1, attempts);
      onlyOneJob(job);

      worker.processNext();

      assertThat(capturedNextAttemptAt()).isEqualTo(NOW_UTC.plus(waits.get(attempts)));
    }
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());

    RagIngestionJob last = fileJob("https://storage/obj?sig=1", 1, 3);
    onlyOneJob(last);
    worker.processNext();

    verify(failures).discardAndReport(eq(last), eq(4), any(), eq("OBJECT_NOT_FOUND"));
  }

  @Test
  void anExpiredOrBadlySignedUrlIsAccessDeniedWithoutRetries() {
    for (int status : new int[] {403, 400}) {
      org.mockito.Mockito.clearInvocations(jobs, failures);
      RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
      onlyOneJob(job);
      org.mockito.Mockito.doThrow(
              new ObjectDownloadException("El almacenamiento rechazó la descarga", status))
          .when(objectDownload).download(any(), any(), any());

      worker.processNext();

      verify(failures).discardAndReport(eq(job), eq(1), any(), eq("OBJECT_ACCESS_DENIED"));
      verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    }
  }

  @Test
  void aMaterialStagedOnReceiptIsIndexedWithoutDownloadingAgain() throws Exception {
    // La URL ya puede estar vencida: el archivo se bajó al recibir el evento.
    RagIngestionJob job = fileJob("https://storage/obj?sig=expired", 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7 apunte".getBytes(StandardCharsets.ISO_8859_1);
    RagIngestionJob staged = withDeclaredHashOf(job, pdf);
    onlyOneJob(staged);
    when(staging.get("c1-v1")).thenReturn(Optional.of(pdf));
    when(documentExtraction.extractTextWithPages(pdf))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, "apunte")), "apunte"));
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(objectDownload, never()).download(any(), any(), any());
    verify(failures).completeAndReport(any(), any(), anyInt());
    verify(staging).delete("c1-v1");
  }

  @Test
  void aDamagedStagedCopyIsDiscardedAndTheMaterialIsDownloadedAgain() throws Exception {
    byte[] pdf = "%PDF-1.7 apunte".getBytes(StandardCharsets.ISO_8859_1);
    RagIngestionJob job = withDeclaredHashOf(fileJob("https://storage/obj?sig=1", 1), pdf);
    onlyOneJob(job);
    when(staging.get("c1-v1"))
        .thenReturn(Optional.of("%PDF-1.7 alterado".getBytes(StandardCharsets.ISO_8859_1)));
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req"))
        .thenReturn(new DownloadedObject(pdf, job.source().contentHash()));
    when(documentExtraction.extractTextWithPages(pdf))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, "apunte")), "apunte"));
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(objectDownload).download("https://storage/obj?sig=1", "tp", "req");
    verify(failures).completeAndReport(any(), any(), anyInt());
    verify(staging, atLeastOnce()).delete("c1-v1");
  }

  @Test
  void aDamagedCopyAndADownloadThatStillMismatchAreRejected() {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    byte[] altered = "%PDF-1.7 alterado".getBytes(StandardCharsets.ISO_8859_1);
    when(staging.get("c1-v1")).thenReturn(Optional.of(altered));
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req"))
        .thenReturn(new DownloadedObject(altered, "f".repeat(64)));

    worker.processNext();

    verify(failures).discardAndReport(eq(job), eq(1), any(), eq("HASH_MISMATCH"));
    verify(staging, atLeastOnce()).delete("c1-v1");
  }

  @Test
  void aRequeuedJobKeepsItsStagedCopyForTheRetry() {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    when(objectDownload.download(any(), any(), any()))
        .thenThrow(new ObjectDownloadException("El almacenamiento rechazó la descarga", 503));

    worker.processNext();

    verify(failures).requeueOwned(eq(job), eq(1), any(OffsetDateTime.class), any());
    verify(staging, never()).delete(any());
  }

  @Test
  void aRetryOverAReplacedClaimIsNotCountedAsQueued() {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    when(objectDownload.download(any(), any(), any()))
        .thenThrow(new ObjectDownloadException("El almacenamiento rechazó la descarga", 503));
    // Otra instancia ya tomó el trabajo: este worker no lo reencoló.
    when(failures.requeueOwned(any(), anyInt(), any(), any())).thenReturn(false);

    worker.processNext();

    verify(failures).requeueOwned(eq(job), eq(1), any(OffsetDateTime.class), any());
    // Sin reencolar ni descartar: el trabajo sigue siendo de la otra instancia.
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
    verify(failures, never()).reportFailed(any(), anyInt(), any(), any());
  }

  /** @return el mismo trabajo con la huella declarada de {@code bytes} */
  private static RagIngestionJob withDeclaredHashOf(RagIngestionJob job, byte[] bytes)
      throws Exception {
    String sha256 =
        java.util.HexFormat.of()
            .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    RagIngestionJob.Source source = job.source();
    return new RagIngestionJob(
        job.identity(),
        new RagIngestionJob.Source(
            source.contentId(), source.sourceType(), source.url(), source.transcriptUrl(),
            source.version(), source.correlation(), source.objectRef(), sha256,
            source.mediaType(), source.fileName(), source.sizeBytes(), source.unit(),
            source.topic(), source.language(), null, null, null, null, null),
        job.progress());
  }

  @Test
  void aStorageServerErrorIsStillRetried() {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    when(objectDownload.download(any(), any(), any()))
        .thenThrow(new ObjectDownloadException("El almacenamiento rechazó la descarga", 503));

    worker.processNext();

    verify(failures).requeueOwned(eq(job), eq(1), any(OffsetDateTime.class), any());
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
  }

  @Test
  void downloadFailuresMapToTheContractCodes() {
    assertThat(RagJobFailureClassifier.stableDetails(new ObjectDownloadException("x", 404)))
        .isEqualTo("OBJECT_NOT_FOUND");
    assertThat(RagJobFailureClassifier.stableDetails(new ObjectDownloadException("x", 403)))
        .isEqualTo("OBJECT_ACCESS_DENIED");
    assertThat(RagJobFailureClassifier.stableDetails(new ObjectDownloadException("x", 302)))
        .isEqualTo("OBJECT_ACCESS_DENIED");
    assertThat(RagJobFailureClassifier.stableDetails(new ObjectDownloadException("x", 413)))
        .isEqualTo("SIZE_LIMIT_EXCEEDED");
    assertThat(RagJobFailureClassifier.stableDetails(new ObjectDownloadException("x", 0)))
        .isEqualTo(RagIngestionJobWorker.SOURCE_UNREACHABLE);
    assertThat(RagJobFailureClassifier.exhaustedDetails(new ObjectDownloadException("x", 503)))
        .isEqualTo(RagIngestionJobWorker.RETRIES_EXHAUSTED);
  }

  @Test
  void aLegacyFileJobStillDownloadsThroughTheGateway() throws Exception {
    RagIngestionJob job = job(SourceType.FILE, "/download", null, 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7 legacy".getBytes();
    when(courseContent.downloadDocument(organization, "/download", "tp", "req")).thenReturn(pdf);
    when(documentExtraction.extractTextWithPages(pdf))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, "pagina")), "pagina"));
    when(ingestion.ingestText(any(), anyList(), any())).thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(courseContent).downloadDocument(organization, "/download", "tp", "req");
    verify(objectDownload, never()).download(any(), any(), any());
    verify(failures).completeAndReport(any(), any(), anyInt());
  }

  @Test
  void aLegacyFileJobWithAPresignedUrlDownloadsThroughStorageAndNeverThroughTheGateway()
      throws Exception {
    // LLM-006: Cursos publica en object.uri una URL prefirmada absoluta. Por el
    // Gateway la rechaza GatewayRelativePath (400 permanente) y el token M2M no
    // debe viajar a otro host: va por la descarga prefirmada y su allowlist.
    String presigned = "https://storage/course-materials/cohorts/x/apunte.pdf?X-Amz-Signature=1";
    RagIngestionJob job = job(SourceType.FILE, presigned, null, 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7 legado prefirmado".getBytes();
    when(objectDownload.download(presigned, "tp", "req"))
        .thenReturn(new DownloadedObject(pdf, "c".repeat(64)));
    when(documentExtraction.extractTextWithPages(pdf))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, "pagina")), "pagina"));
    when(ingestion.ingestText(any(), anyList(), any())).thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(objectDownload).download(presigned, "tp", "req");
    verify(courseContent, never()).downloadDocument(any(), any(), any(), any());
    verify(failures).completeAndReport(any(), any(), anyInt());
  }

  @Test
  void aLegacyPresignedFileWhoseTypeCannotBeDeterminedIsRejectedBeforeDownloading() {
    RagIngestionJob job = job(SourceType.FILE, "https://storage/cohorts/x/objeto?sig=1", null, 1);
    onlyOneJob(job);

    worker.processNext();

    verify(objectDownload, never()).download(any(), any(), any());
    verify(courseContent, never()).downloadDocument(any(), any(), any(), any());
    verify(failures).discardAndReport(eq(job), eq(1), any(), eq("UNSUPPORTED_MEDIA_TYPE"));
  }

  @Test
  void aLegacyPresignedFileWhoseContentIsNotTheExtensionTypeIsAnInvalidFile() {
    String presigned = "https://storage/cohorts/x/apunte.pdf?sig=1";
    RagIngestionJob job = job(SourceType.FILE, presigned, null, 1);
    onlyOneJob(job);
    when(objectDownload.download(presigned, "tp", "req"))
        .thenReturn(new DownloadedObject("no soy un pdf".getBytes(), "c".repeat(64)));

    worker.processNext();

    verify(failures).discardAndReport(eq(job), eq(1), any(), eq("INVALID_FILE"));
  }

  @Test
  void aFileWithAMediaTypeOutsideTheContractIsRejectedBeforeDownloading() {
    RagIngestionJob gif = fileJob("https://storage/obj?sig=1", "image/gif", "f.gif");
    onlyOneJob(gif);

    worker.processNext();

    verify(objectDownload, never()).download(any(), any(), any());
    verify(failures).discardAndReport(eq(gif), eq(1), any(), eq("UNSUPPORTED_MEDIA_TYPE"));
  }

  @Test
  void aDocxFileIsIndexedWithoutPdfDiagramSignals() throws Exception {
    // Caso real del server (2026-10-15): un .docx publicado por Cursos.
    RagIngestionJob docx =
        fileJob(
            "https://storage/obj?sig=1",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "resumen backend.docx");
    onlyOneJob(docx);
    byte[] bytes = "PK\u0003\u0004word/document.xml".getBytes(StandardCharsets.ISO_8859_1);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "Resumen de backend"));
    when(documentExtraction.extractTextWithPages(bytes))
        .thenReturn(new ExtractedDocument(1, pages, "Resumen de backend"));
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(ingestion).ingestText(docx, pages, bytes);
    verify(failures).completeAndReport(any(), any(), anyInt());
    verifyNoInteractions(diagramDetection);
  }

  @Test
  void aCsvFileHasNoSignatureAndIsIndexedFromItsText() throws Exception {
    RagIngestionJob csv = fileJob("https://storage/obj?sig=1", "text/csv", "notas.csv");
    onlyOneJob(csv);
    byte[] bytes = "alumno,nota\nAna,9\n".getBytes(StandardCharsets.UTF_8);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "alumno,nota Ana,9"));
    when(documentExtraction.extractTextWithPages(bytes))
        .thenReturn(new ExtractedDocument(1, pages, "alumno,nota Ana,9"));
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(ingestion).ingestText(csv, pages, bytes);
    verify(failures).completeAndReport(any(), any(), anyInt());
  }

  @Test
  void processesAnHtmlFileEndToEnd() {
    RagIngestionJob html = fileJob("https://storage/obj?sig=1", "text/html", "unidad.html");
    onlyOneJob(html);
    byte[] bytes = "<html><body><h2>Microservicios</h2><p>Texto.</p></body></html>"
        .getBytes(StandardCharsets.UTF_8);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "Microservicios\n\nTexto."));
    when(htmlExtraction.extract(bytes)).thenReturn(pages);
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(htmlExtraction).extract(bytes);
    verify(ingestion).ingestText(html, pages, bytes);
    verify(failures).completeAndReport(any(), any(), anyInt());
    verifyNoInteractions(documentExtraction, diagramDetection, ocr);
  }

  @Test
  void htmlWithoutTextIsAPermanentQualityFailureWithoutRetries() {
    RagIngestionJob html = fileJob("https://storage/obj?sig=1", "text/html", "vacio.html");
    onlyOneJob(html);
    byte[] bytes = "<html><body><script>alert('x')</script></body></html>"
        .getBytes(StandardCharsets.UTF_8);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    when(htmlExtraction.extract(bytes)).thenReturn(List.of());

    worker.processNext();

    verify(ingestion, never()).ingestText(any(), anyList(), any());
    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(failures)
        .discardAndReport(eq(html), eq(1), any(), eq(RagIngestionJobWorker.QUALITY_CHECK_FAILED));
    verify(failures, never()).requeueOwned(any(), anyInt(), any(), any());
  }

  @Test
  void htmlNestedTooDeepIsAPermanentQualityFailureWithoutRetries() {
    RagIngestionJob html = fileJob("https://storage/obj?sig=1", "text/html", "hondo.html");
    onlyOneJob(html);
    byte[] bytes = "<html><body><span><p>x</p></span></body></html>"
        .getBytes(StandardCharsets.UTF_8);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    when(htmlExtraction.extract(bytes)).thenThrow(new HtmlNestingTooDeepException(256));

    worker.processNext();

    verify(ingestion, never()).ingestText(any(), anyList(), any());
    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(failures)
        .discardAndReport(eq(html), eq(1), any(), eq(RagIngestionJobWorker.QUALITY_CHECK_FAILED));
  }

  @Test
  void anHtmlJobWithoutAConfiguredExtractorIsReportedAsInvalidFile() {
    RagIngestionJob html = fileJob("https://storage/obj?sig=1", "text/html", "unidad.html");
    onlyOneJob(html);
    byte[] bytes = "<html><body><p>texto</p></body></html>".getBytes(StandardCharsets.UTF_8);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));

    newWorkerWithoutHtml().processNext();

    verify(ingestion, never()).ingestText(any(), anyList(), any());
    verify(failures)
        .discardAndReport(eq(html), eq(1), any(), eq("INVALID_FILE"));
  }

  @Test
  void aMarkdownFileStillUsesTheMarkdownExtractor() {
    RagIngestionJob markdown = fileJob("https://storage/obj?sig=1", "text/markdown", "guia.md");
    onlyOneJob(markdown);
    byte[] bytes = "# Guía\n\nTexto.".getBytes(StandardCharsets.UTF_8);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "Guía\n\nTexto."));
    when(markdownExtraction.extract("# Guía\n\nTexto.", null, null)).thenReturn(pages);
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(markdownExtraction).extract("# Guía\n\nTexto.", null, null);
    verify(ingestion).ingestText(markdown, pages, bytes);
    verifyNoInteractions(htmlExtraction, documentExtraction, diagramDetection, ocr);
  }

  @Test
  void aPngWithTextIsIndexedFromItsOcrText() {
    RagIngestionJob png = fileJob("https://storage/obj?sig=1", "image/png", "pizarron.png");
    onlyOneJob(png);
    byte[] bytes = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0};
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(true);
    when(ocr.recognizeImage(bytes, Duration.ofSeconds(30)))
        .thenReturn(Optional.of("  Patrón Saga: compensaciones  "));
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(ingestion)
        .ingestText(png, List.of(new ExtractedPage(1, "Patrón Saga: compensaciones")), bytes);
    verify(failures).completeAndReport(any(), any(), anyInt());
    verifyNoInteractions(documentExtraction, diagramDetection);
  }

  @Test
  void anImageWithoutTextIsAQualityFailureAndIsNotIndexed() {
    RagIngestionJob jpeg = fileJob("https://storage/obj?sig=1", "image/jpeg", "foto.jpg");
    onlyOneJob(jpeg);
    byte[] bytes = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(true);
    when(ocr.recognizeImage(any(), any())).thenReturn(Optional.of("   "));

    worker.processNext();

    verify(ingestion, never()).ingestText(any(), anyList(), any());
    verify(failures)
        .reportFailed(
            eq(jpeg), eq(1), any(), eq(RagIngestionJobWorker.QUALITY_BELOW_THRESHOLD));
  }

  @Test
  void anImageIsRejectedBeforeDownloadingWhenOcrIsDisabled() {
    // Sin OCR no es "imagen sin texto": este entorno no puede procesar imágenes.
    RagIngestionJob png = fileJob("https://storage/obj?sig=1", "image/png", "pizarron.png");
    onlyOneJob(png);
    when(ocr.isEnabled()).thenReturn(false);

    worker.processNext();

    verify(objectDownload, never()).download(any(), any(), any());
    verify(failures).discardAndReport(eq(png), eq(1), any(), eq("UNSUPPORTED_MEDIA_TYPE"));
    verify(failures, never()).reportFailed(any(), anyInt(), any(), any());
  }

  @Test
  void anOcrTimeoutIsTransientAndTheImageIsRetried() {
    RagIngestionJob png = fileJob("https://storage/obj?sig=1", "image/png", "pizarron.png");
    onlyOneJob(png);
    byte[] bytes = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0};
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(true);
    when(ocr.recognizeImage(any(), any())).thenThrow(new OcrTimeoutException("lento"));

    worker.processNext();

    verify(failures).requeueOwned(eq(png), eq(1), any(OffsetDateTime.class), any());
    verify(failures, never()).reportFailed(any(), anyInt(), any(), any());
    verify(ingestion, never()).ingestText(any(), anyList(), any());
  }

  @Test
  void anImageWhoseOcrTimesOutOnItsSecondAttemptIsNotRetriedAgain() {
    // Tesseract sigue corriendo tras un timeout: más reintentos solo ocupan los hilos del OCR.
    RagIngestionJob first = fileJob("https://storage/obj?sig=1", "image/png", "pizarron.png");
    RagIngestionJob png = new RagIngestionJob(
        new RagIngestionJob.Identity(first.id(), cohort), first.source(),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
    onlyOneJob(png);
    byte[] bytes = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0};
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(true);
    when(ocr.recognizeImage(any(), any())).thenThrow(new OcrTimeoutException("lento"));

    worker.processNext();

    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(failures)
        .reportFailed(eq(png), eq(2), any(), eq(RagIngestionJobWorker.QUALITY_BELOW_THRESHOLD));
  }

  @Test
  void aDeclaredDocxWhoseContentIsAWorkbookIsRejectedAsInvalidFile() throws Exception {
    // La firma solo distingue ZIP de OLE2: el tipo real lo da la detección por contenido.
    RagIngestionJob docx =
        fileJob(
            "https://storage/obj?sig=1",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "f.docx");
    onlyOneJob(docx);
    byte[] bytes = "PK\u0003\u0004xl/workbook.xml".getBytes(StandardCharsets.ISO_8859_1);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(bytes));
    when(documentExtraction.detectMediaType(bytes))
        .thenReturn("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    worker.processNext();

    verify(failures).discardAndReport(eq(docx), eq(1), any(), eq("INVALID_FILE"));
    verify(documentExtraction, never()).extractTextWithPages(any());
  }

  @Test
  void aDeclaredDocxWhoseBytesAreAPdfIsRejectedAsInvalidFile() {
    RagIngestionJob docx =
        fileJob(
            "https://storage/obj?sig=1",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "f.docx");
    onlyOneJob(docx);
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req"))
        .thenReturn(stored("%PDF-1.7".getBytes(StandardCharsets.ISO_8859_1)));

    worker.processNext();

    verify(failures).discardAndReport(eq(docx), eq(1), any(), eq("INVALID_FILE"));
    verify(ingestion, never()).ingestText(any(), anyList(), any());
  }

  @Test
  void aFileOverTheDeclaredSizeLimitIsRejectedBeforeDownloading() {
    RagIngestionJob base = fileJob("https://storage/obj?sig=1", 1);
    RagIngestionJob tooBig =
        new RagIngestionJob(
            base.identity(),
            new RagIngestionJob.Source(
                "c1", SourceType.FILE, "https://storage/obj?sig=1", null, 1,
                new RagIngestionJob.Correlation("tp", "req"),
                "course-materials/cohorts/x/f.pdf", "a".repeat(64), "application/pdf", "f.pdf",
                30L * 1024 * 1024, null, null, null, null, null, null, null, null),
            base.progress());
    onlyOneJob(tooBig);

    worker.processNext();

    verify(objectDownload, never()).download(any(), any(), any());
    verify(failures)
        .discardAndReport(eq(tooBig), eq(1), any(), eq("SIZE_LIMIT_EXCEEDED"));
  }

  @Test
  void aFileWithoutThePdfSignatureIsRejectedAsInvalidFile() {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    byte[] notPdf = "GIF89a...".getBytes();
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(notPdf));

    worker.processNext();

    verify(failures)
        .discardAndReport(eq(job), eq(1), any(), eq("INVALID_FILE"));
  }

  @Test
  void aVideoWithTranscriptUrlNormalizesTheDownloadedTranscript() {
    RagIngestionJob job = job(SourceType.VIDEO, "https://youtube.com/watch?v=1", "/transcript", 1);
    onlyOneJob(job);
    when(courseContent.downloadTranscript(organization, "/transcript", "tp", "req"))
        .thenReturn("WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nHola mundo");
    when(ingestion.ingestText(any(), anyList(), any())).thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    verify(ingestion).ingestText(job, List.of(new ExtractedPage(1, "Hola mundo")), null);
  }

  @Test
  void aTransientFailureIsRequeued() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new UncheckedIOException(new SocketTimeoutException("timeout")));

    worker.processNext();

    verify(failures).requeueOwned(eq(job), eq(1), any(OffsetDateTime.class), any());
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
  }

  @Test
  void aDatabaseFailureWhileIndexingIsRequeuedInsteadOfGoingToTheDeadLetterQueueOnTheFirstAttempt() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto principal");
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenThrow(new CannotAcquireLockException("deadlock al indexar"));

    worker.processNext();

    verify(failures).requeueOwned(eq(job), eq(1), any(OffsetDateTime.class), any());
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
  }

  @Test
  void aStructuralDatabaseFailureStillSpendsTheRetryBudgetBeforeTheDeadLetterQueue() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto principal");
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenThrow(new DataIntegrityViolationException("restricción violada"));

    worker.processNext();

    // Decisión deliberada: la cola acota el daño (cuatro intentos y después DLQ con
    // su evento) a cambio de no llevar el detalle del error de JDBC al dominio.
    verify(failures).requeueOwned(eq(job), eq(1), any(OffsetDateTime.class), any());
  }

  @Test
  void theFirstRetryWaitsThirtySeconds() {
    givenATransientFailureAfterAttempts(0);

    assertThat(capturedNextAttemptAt()).isEqualTo(NOW_UTC.plusSeconds(30));
  }

  @Test
  void theSecondRetryWaitsTwoMinutes() {
    givenATransientFailureAfterAttempts(1);

    assertThat(capturedNextAttemptAt()).isEqualTo(NOW_UTC.plusSeconds(120));
  }

  @Test
  void theThirdRetryWaitsFiveMinutes() {
    givenATransientFailureAfterAttempts(2);

    assertThat(capturedNextAttemptAt()).isEqualTo(NOW_UTC.plusSeconds(300));
  }

  @Test
  void theFourthAttemptIsTheLastOneAndEndsInDlq() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1, 3);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new UncheckedIOException(new SocketTimeoutException("timeout")));

    worker.processNext();

    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    // El worker solo decide el código; el descarte y el aviso al outbox son del
    // reporter, que los mete en la misma transacción.
    verify(failures)
        .discardAndReport(
            eq(job), eq(4), any(), eq(RagIngestionJobWorker.RETRIES_EXHAUSTED));
  }

  @Test
  void anUnknownFailureIsNotRetriedAndEndsInDlqOnTheFirstAttempt() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new IllegalStateException("raro"));

    worker.processNext();

    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(failures).discardAndReport(eq(job), eq(1), any(), any());
  }

  @Test
  void anEmbeddingTimeoutIsRetriedBecauseItIsSaturacionAndNotABadMaterial() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenThrow(new EmbeddingTimeoutException("el proveedor no responde"));

    worker.processNext();

    verify(failures).requeueOwned(eq(job), eq(1), any(OffsetDateTime.class), any());
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
  }

  @Test
  void aPermanentEmbeddingConfigurationFailureLeavesTheJobFailed() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto principal");
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenThrow(
            new EmbeddingConfigurationException("La función embedding está deshabilitada"));

    worker.processNext();

    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(failures)
        .reportFailed(
            eq(job),
            eq(1),
            eq("EMBEDDING_CONFIG_ERROR"),
            eq(RagIngestionJobWorker.PROCESSING_ERROR));
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
  }

  @Test
  void anInvalidEmbeddingVectorLeavesTheJobFailed() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto principal");
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenThrow(new InvalidEmbeddingException("384 dimensiones"));

    worker.processNext();

    verify(failures)
        .reportFailed(
            eq(job),
            eq(1),
            eq("INVALID_EMBEDDING"),
            eq(RagIngestionJobWorker.PROCESSING_ERROR));
  }

  /** @param attempts intentos ya consumidos, para simular el reintento en curso */
  private void givenATransientFailureAfterAttempts(int attempts) {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1, attempts);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new UncheckedIOException(new SocketTimeoutException("timeout")));
    worker.processNext();
  }

  @Test
  void aPermanentFailureGoesToDlqAndEmitsTheFailureEvent() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenThrow(new TranscriptNotFoundException("https://x"));

    worker.processNext();

    verify(failures).discardAndReport(eq(job), eq(1), any(), any());
  }

  @Test
  void aRemovedMaterialIsNeitherRetriedNorReportedAsAFailure() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto");
    when(ingestion.ingestText(eq(job), anyList(), any()))
        .thenThrow(new RagMaterialIndexer.MaterialRemovedException("c1"));

    worker.processNext();

    // El listener ya lo dejó en DEAD_LETTER: reintentarlo ni informar un fallo
    // solo introduciría ruido para Tema 02.
    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
  }

  @Test
  void aDisabledVideoGoesStraightToDlq() {
    worker = newWorker(false);
    RagIngestionJob job = job(SourceType.VIDEO, "https://v", null, 1);
    onlyOneJob(job);

    worker.processNext();

    verify(videoTranscript, never()).extractTranscript(any());
    verify(failures)
        .discardAndReport(
            eq(job),
            anyInt(),
            eq("La extracción de video está deshabilitada"),
            eq(RagIngestionJobWorker.VIDEO_DISABLED));
  }

  @Test
  void heartbeatRenewsTheLeaseOfTheJobBeingProcessed() throws Exception {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    when(jobs.claimNextQueued()).thenReturn(Optional.of(job), Optional.empty());
    when(urlExtraction.extractMainText("https://x"))
        .thenAnswer(
            invocation -> {
              started.countDown();
              try {
                release.await();
              } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
              }
              return "texto";
            });
    when(ingestion.ingestText(any(), anyList(), any()))
        .thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    Thread processing = Thread.ofPlatform().start(worker::processNext);
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

    worker.heartbeatRunningJobs();

    verify(jobs).touchClaims(org.mockito.ArgumentMatchers.argThat(claims -> claims.contains(job)));
    release.countDown();
    processing.join(5000);
  }

  @Test
  void recoversOrphanedRunningJobsOnEveryTick() {    when(jobs.claimNextQueued()).thenReturn(Optional.empty());

    worker.processNext();

    // PROCESSING_ERROR, no RETRIES_EXHAUSTED: el material puede estar bien, lo
    // que se agotó fueron los intentos de una plataforma que perdió al worker.
    // El tercer argumento es el backoff que se aplica al reencolar, para que el
    // huérfano no sea reclamable en el mismo tick.
    verify(failures)
        .recoverAndReport(
            eq(NOW_UTC.minusSeconds(900)),
            eq(4),
            eq(BACKOFF.get(0)),
            eq(RagIngestionJobWorker.PROCESSING_ERROR));
  }

  @Test
  void recoversBeforeClaimingSoAStaleJobIsProcessedInTheSameTick() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto");
    when(ingestion.ingestText(any(), anyList(), any())).thenReturn(new RagMaterialIndexer.Indexed(document(), 1));

    worker.processNext();

    InOrder order = inOrder(failures, jobs);
    order.verify(failures).recoverAndReport(any(), eq(4), any(), any());
    order.verify(jobs).claimNextQueued();
  }

  @Test
  void theFailureEventCarriesAStableCodeAndNotTheUrlOrTheStackTrace() {
    RagIngestionJob job = job(SourceType.LINK, "http://169.254.169.254/latest/", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("http://169.254.169.254/latest/"))
        .thenThrow(new HtmlExtractionException("http://169.254.169.254/latest/", 400));

    worker.processNext();

    assertThat(capturedDetails())
        .isEqualTo(RagIngestionJobWorker.SOURCE_REJECTED)
        .doesNotContain("169.254.169.254")
        .doesNotContain("Exception");
  }

  @Test
  void theLastErrorIsAStableCodeWithoutTheRawUrl() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new HtmlExtractionException("https://x", 400, new SocketTimeoutException("timeout")));

    worker.processNext();

    verify(failures)
        .discardAndReport(
            eq(job),
            eq(1),
            eq(RagIngestionJobWorker.SOURCE_REJECTED),
            eq(RagIngestionJobWorker.SOURCE_REJECTED));
  }

  @Test
  void aServerErrorIsRetriedAndEmitsNoFailureEvent() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new HtmlExtractionException("https://x", 500));

    worker.processNext();

    verify(failures).requeueOwned(eq(job), eq(1), any(OffsetDateTime.class), any());
    verify(failures, never()).discardAndReport(any(), anyInt(), any(), any());
  }

  @Test
  void stableDetailsMapsEveryPermanentFailureToItsCode() {
    assertThat(RagJobFailureClassifier.stableDetails(new InvalidDocumentSourceException("cifrado")))
        .isEqualTo(RagIngestionJobWorker.INVALID_SOURCE);
    assertThat(RagJobFailureClassifier.stableDetails(new TranscriptNotFoundException("u")))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_UNAVAILABLE);
    assertThat(RagJobFailureClassifier.stableDetails(new HtmlExtractionException("u", 403)))
        .isEqualTo(RagIngestionJobWorker.SOURCE_REJECTED);
    assertThat(RagJobFailureClassifier.stableDetails(new HtmlExtractionException("u", 502)))
        .isEqualTo(RagIngestionJobWorker.SOURCE_UNREACHABLE);
    assertThat(RagJobFailureClassifier.stableDetails(new CourseContentException("/d", 404, "no")))
        .isEqualTo(RagIngestionJobWorker.GATEWAY_REJECTED);
    assertThat(RagJobFailureClassifier.stableDetails(new CourseContentException("/d", 503, "caido")))
        .isEqualTo(RagIngestionJobWorker.GATEWAY_UNREACHABLE);
    assertThat(RagJobFailureClassifier.stableDetails(new IllegalStateException("raro")))
        .isEqualTo(RagIngestionJobWorker.PROCESSING_ERROR);
  }

  @Test
  void stableDetailsWalksTheCauseChain() {
    RuntimeException wrapped =
        new RuntimeException("outer", new CourseContentException("/d", 404, "no existe"));

    assertThat(RagJobFailureClassifier.stableDetails(wrapped))
        .isEqualTo(RagIngestionJobWorker.GATEWAY_REJECTED);
  }

  @Test
  void anInvalidSourceDocumentIsDiscardedWithoutRetrying() throws Exception {
    RagIngestionJob job = fileJob("https://storage/obj?sig=1", 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7".getBytes();
    when(objectDownload.download("https://storage/obj?sig=1", "tp", "req")).thenReturn(stored(pdf));
    when(documentExtraction.extractTextWithPages(pdf))
        .thenThrow(new InvalidDocumentSourceException("documento cifrado"));

    worker.processNext();

    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(failures)
        .discardAndReport(eq(job), eq(1), any(), eq(RagIngestionJobWorker.INVALID_SOURCE));
  }

  private String capturedDetails() {
    ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
    verify(failures).discardAndReport(any(), anyInt(), any(), captor.capture());
    return captor.getValue();
  }
}
