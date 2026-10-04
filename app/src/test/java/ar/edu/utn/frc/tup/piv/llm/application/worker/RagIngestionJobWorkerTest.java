package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RagIngestionJobWorker.MaterialIngestionFailedPayload;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class RagIngestionJobWorkerTest {
  /** Instante fijo: hace determinista el cálculo del próximo intento. */
  private static final Instant NOW = Instant.parse("2026-10-03T12:00:00Z");

  /** El mismo instante en el huso que usa el worker. */
  private static final OffsetDateTime NOW_UTC = NOW.atOffset(ZoneOffset.UTC);

  /** Backoff de la US #4446: 30 s, 2 min y 5 min. */
  private static final List<Duration> BACKOFF =
      List.of(Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofSeconds(300));

  private final UUID cohort = UUID.randomUUID();
  private RagIngestionJobRepository jobs;
  private RagMaterialIndexer ingestion;
  private UrlExtractionPort urlExtraction;
  private CourseContentPort courseContent;
  private VideoTranscriptPort videoTranscript;
  private DocumentExtractionPort documentExtraction;
  private KafkaEventProducer eventProducer;
  private Clock clock;
  private RagIngestionJobWorker worker;

  @BeforeEach
  void setUp() {
    jobs = mock(RagIngestionJobRepository.class);
    ingestion = mock(RagMaterialIndexer.class);
    urlExtraction = mock(UrlExtractionPort.class);
    courseContent = mock(CourseContentPort.class);
    videoTranscript = mock(VideoTranscriptPort.class);
    documentExtraction = mock(DocumentExtractionPort.class);
    eventProducer = mock(KafkaEventProducer.class);
    clock = Clock.fixed(NOW, ZoneOffset.UTC);
    worker = newWorker(true);
  }

  private RagIngestionJobWorker newWorker(boolean videoEnabled) {
    return new RagIngestionJobWorker(
        new RagIngestionJobWorker.Dependencies(
            jobs,
            ingestion,
            new RagIngestionJobWorker.Extractors(
                urlExtraction, courseContent, videoTranscript, documentExtraction)),
        new RagIngestionJobWorker.Options(
            eventProducer, videoEnabled, 25L * 1024 * 1024, clock, BACKOFF));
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

  /** @return el instante exacto al que el worker reprogramó el trabajo. */
  private OffsetDateTime capturedNextAttemptAt() {
    ArgumentCaptor<OffsetDateTime> captor = ArgumentCaptor.forClass(OffsetDateTime.class);
    verify(jobs).requeue(any(), anyInt(), captor.capture(), any());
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
  void processesALinkJobEndToEnd() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto principal");
    RagDocument indexed = document();
    when(ingestion.ingestText(eq(job), anyList())).thenReturn(indexed);

    worker.processNext();

    verify(ingestion).ingestText(job, List.of(new ExtractedPage(1, "texto principal")));
    verify(jobs).markSucceeded(job.id(), indexed.id());
  }

  @Test
  void processesAFileJobDownloadingThroughTheGateway() throws Exception {
    RagIngestionJob job = job(SourceType.FILE, "/download", null, 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7 contenido".getBytes();
    when(courseContent.downloadDocument("/download", "tp", "req")).thenReturn(pdf);
    when(documentExtraction.extractTextWithPages(pdf))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, "pagina")), "pagina"));
    when(ingestion.ingestText(any(), anyList())).thenReturn(document());

    worker.processNext();

    verify(courseContent).downloadDocument("/download", "tp", "req");
    verify(jobs).markSucceeded(any(), any());
  }

  @Test
  void aVideoWithTranscriptUrlNormalizesTheDownloadedTranscript() {
    RagIngestionJob job = job(SourceType.VIDEO, "https://youtube.com/watch?v=1", "/transcript", 1);
    onlyOneJob(job);
    when(courseContent.downloadTranscript("/transcript", "tp", "req"))
        .thenReturn("WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nHola mundo");
    when(ingestion.ingestText(any(), anyList())).thenReturn(document());

    worker.processNext();

    verify(ingestion).ingestText(job, List.of(new ExtractedPage(1, "Hola mundo")));
  }

  @Test
  void aTransientFailureIsRequeued() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new UncheckedIOException(new SocketTimeoutException("timeout")));

    worker.processNext();

    verify(jobs).requeue(eq(job.id()), eq(1), any(OffsetDateTime.class), any());
    verify(jobs, never()).markDeadLetter(any(), anyInt(), any());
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
    verify(jobs).markDeadLetter(eq(job.id()), eq(4), any());
    verify(eventProducer)
        .enqueue(
            eq(KafkaTopics.LLM_EVENTS),
            eq(cohort.toString()),
            eq("COURSE_MATERIAL_INGESTION_FAILED"),
            any());
    // Agotar reintentos no es un fallo no reconocido: se reporta como tal para que
    // Tema 02 no lo cuente como error de plataforma.
    assertThat(capturedPayload().details())
        .isEqualTo(RagIngestionJobWorker.RETRIES_EXHAUSTED);
  }

  @Test
  void anUnknownFailureIsNotRetriedAndEndsInDlqOnTheFirstAttempt() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new IllegalStateException("raro"));

    worker.processNext();

    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(jobs).markDeadLetter(eq(job.id()), eq(1), any());
  }

  @Test
  void anEmbeddingTimeoutIsRetriedBecauseItIsSaturacionAndNotABadMaterial() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(ingestion.ingestText(any(), anyList()))
        .thenThrow(new EmbeddingTimeoutException("el proveedor no responde"));

    worker.processNext();

    verify(jobs).requeue(eq(job.id()), eq(1), any(OffsetDateTime.class), any());
    verify(jobs, never()).markDeadLetter(any(), anyInt(), any());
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

    verify(jobs).markDeadLetter(eq(job.id()), eq(1), any());
    // La clave de partición es el courseCohorteId, no el contentId (AGENTS.md §2).
    verify(eventProducer)
        .enqueue(
            eq(KafkaTopics.LLM_EVENTS),
            eq(cohort.toString()),
            eq("COURSE_MATERIAL_INGESTION_FAILED"),
            any());
  }

  @Test
  void aRemovedMaterialIsNeitherRetriedNorReportedAsAFailure() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto");
    when(ingestion.ingestText(eq(job), anyList()))
        .thenThrow(new RagMaterialIndexer.MaterialRemovedException("c1"));

    worker.processNext();

    // El listener ya lo dejó en DEAD_LETTER: reintentarlo ni informar un fallo
    // solo introduciría ruido para Tema 02.
    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(jobs, never()).markDeadLetter(any(), anyInt(), any());
    verify(eventProducer, never()).enqueue(any(), any(), any(), any());
  }

  @Test
  void aDisabledVideoGoesStraightToDlq() {
    worker = newWorker(false);
    RagIngestionJob job = job(SourceType.VIDEO, "https://v", null, 1);
    onlyOneJob(job);

    worker.processNext();

    verify(videoTranscript, never()).extractTranscript(any());
    verify(jobs).markDeadLetter(eq(job.id()), anyInt(), eq("La extracción de video está deshabilitada"));
  }

  @Test
  void recoversOrphanedRunningJobsOnEveryTick() {
    when(jobs.claimNextQueued()).thenReturn(Optional.empty());

    worker.processNext();

    verify(jobs).recoverStaleRunning(eq(NOW_UTC.minusSeconds(900)), eq(4));
  }

  @Test
  void recoversBeforeClaimingSoAStaleJobIsProcessedInTheSameTick() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenReturn("texto");
    when(ingestion.ingestText(any(), anyList())).thenReturn(document());

    worker.processNext();

    InOrder order = inOrder(jobs);
    order.verify(jobs).recoverStaleRunning(eq(NOW_UTC.minusSeconds(900)), eq(4));
    order.verify(jobs).claimNextQueued();
  }

  @Test
  void theFailureEventCarriesAStableCodeAndNotTheUrlOrTheStackTrace() {
    RagIngestionJob job = job(SourceType.LINK, "http://169.254.169.254/latest/", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("http://169.254.169.254/latest/"))
        .thenThrow(new HtmlExtractionException("http://169.254.169.254/latest/", 400));

    worker.processNext();

    MaterialIngestionFailedPayload payload = capturedPayload();
    assertThat(payload.reason()).isEqualTo(RagIngestionJobWorker.PERMANENT_ERROR);
    assertThat(payload.details()).isEqualTo(RagIngestionJobWorker.SOURCE_REJECTED);
    assertThat(payload.details()).doesNotContain("169.254.169.254").doesNotContain("Exception");
  }

  @Test
  void theRawFailureMessageStaysInternalInLastError() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new HtmlExtractionException("https://x", 400, new SocketTimeoutException("timeout")));

    worker.processNext();

    verify(jobs).markDeadLetter(eq(job.id()), eq(1), argThat(message -> message.contains("https://x")));
    assertThat(capturedPayload().details()).isEqualTo(RagIngestionJobWorker.SOURCE_REJECTED);
  }

  @Test
  void aServerErrorIsRetriedAndEmitsNoFailureEvent() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x"))
        .thenThrow(new HtmlExtractionException("https://x", 500));

    worker.processNext();

    verify(jobs).requeue(eq(job.id()), eq(1), any(OffsetDateTime.class), any());
    verify(jobs, never()).markDeadLetter(any(), anyInt(), any());
    verify(eventProducer, never()).enqueue(any(), any(), any(), any());
  }

  @Test
  void stableDetailsMapsEveryPermanentFailureToItsCode() {
    assertThat(RagIngestionJobWorker.stableDetails(new InvalidDocumentSourceException("cifrado")))
        .isEqualTo(RagIngestionJobWorker.INVALID_SOURCE);
    assertThat(RagIngestionJobWorker.stableDetails(new TranscriptNotFoundException("u")))
        .isEqualTo(RagIngestionJobWorker.TRANSCRIPT_UNAVAILABLE);
    assertThat(RagIngestionJobWorker.stableDetails(new HtmlExtractionException("u", 403)))
        .isEqualTo(RagIngestionJobWorker.SOURCE_REJECTED);
    assertThat(RagIngestionJobWorker.stableDetails(new HtmlExtractionException("u", 502)))
        .isEqualTo(RagIngestionJobWorker.SOURCE_UNREACHABLE);
    assertThat(RagIngestionJobWorker.stableDetails(new CourseContentException("/d", 404, "no")))
        .isEqualTo(RagIngestionJobWorker.GATEWAY_REJECTED);
    assertThat(RagIngestionJobWorker.stableDetails(new CourseContentException("/d", 503, "caido")))
        .isEqualTo(RagIngestionJobWorker.GATEWAY_UNREACHABLE);
    assertThat(RagIngestionJobWorker.stableDetails(new IllegalStateException("raro")))
        .isEqualTo(RagIngestionJobWorker.PROCESSING_ERROR);
  }

  @Test
  void stableDetailsWalksTheCauseChain() {
    RuntimeException wrapped =
        new RuntimeException("outer", new CourseContentException("/d", 404, "no existe"));

    assertThat(RagIngestionJobWorker.stableDetails(wrapped))
        .isEqualTo(RagIngestionJobWorker.GATEWAY_REJECTED);
  }

  @Test
  void anInvalidSourceDocumentIsDiscardedWithoutRetrying() throws Exception {
    RagIngestionJob job = job(SourceType.FILE, "/download", null, 1);
    onlyOneJob(job);
    byte[] pdf = "%PDF-1.7".getBytes();
    when(courseContent.downloadDocument("/download", "tp", "req")).thenReturn(pdf);
    when(documentExtraction.extractTextWithPages(pdf))
        .thenThrow(new InvalidDocumentSourceException("documento cifrado"));

    worker.processNext();

    verify(jobs, never()).requeue(any(), anyInt(), any(), any());
    verify(jobs).markDeadLetter(eq(job.id()), eq(1), any());
    assertThat(capturedPayload().details()).isEqualTo(RagIngestionJobWorker.INVALID_SOURCE);
  }

  @SuppressWarnings("unchecked")
  private MaterialIngestionFailedPayload capturedPayload() {
    ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
    verify(eventProducer)
        .enqueue(
            eq(KafkaTopics.LLM_EVENTS),
            eq(cohort.toString()),
            eq("COURSE_MATERIAL_INGESTION_FAILED"),
            captor.capture());
    return (MaterialIngestionFailedPayload) captor.getValue();
  }
}
