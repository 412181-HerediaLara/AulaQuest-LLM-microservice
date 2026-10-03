package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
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
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RagIngestionJobWorkerTest {
  private final UUID cohort = UUID.randomUUID();
  private RagIngestionJobRepository jobs;
  private RagMaterialIndexer ingestion;
  private UrlExtractionPort urlExtraction;
  private CourseContentPort courseContent;
  private VideoTranscriptPort videoTranscript;
  private DocumentExtractionPort documentExtraction;
  private KafkaEventProducer eventProducer;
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
    worker = newWorker(true);
  }

  private RagIngestionJobWorker newWorker(boolean videoEnabled) {
    return new RagIngestionJobWorker(
        new RagIngestionJobWorker.Dependencies(
            jobs,
            ingestion,
            new RagIngestionJobWorker.Extractors(
                urlExtraction, courseContent, videoTranscript, documentExtraction)),
        new RagIngestionJobWorker.Options(eventProducer, videoEnabled, 25L * 1024 * 1024));
  }

  private RagIngestionJob job(SourceType type, String url, String transcriptUrl, int version) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), cohort),
        new RagIngestionJob.Source(
            "c1", type, url, transcriptUrl, version, new RagIngestionJob.Correlation("tp", "req")),
        new RagIngestionJob.Progress(RagJobState.QUEUED, 0, null, null));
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
  void aPermanentFailureGoesToDlqAndEmitsTheFailureEvent() {
    RagIngestionJob job = job(SourceType.LINK, "https://x", null, 1);
    onlyOneJob(job);
    when(urlExtraction.extractMainText("https://x")).thenThrow(new TranscriptNotFoundException("https://x"));

    worker.processNext();

    verify(jobs).markDeadLetter(eq(job.id()), eq(1), any());
    verify(eventProducer)
        .enqueue(eq(KafkaTopics.LLM_EVENTS), eq("c1"), eq("COURSE_MATERIAL_INGESTION_FAILED"), any());
  }

  @Test
  void aDisabledVideoGoesStraightToDlq() {
    worker = newWorker(false);
    RagIngestionJob job = job(SourceType.VIDEO, "https://v", null, 1);
    onlyOneJob(job);

    worker.processNext();

    verify(videoTranscript, never()).extractTranscript(any());
    verify(jobs).markDeadLetter(eq(job.id()), anyInt(), eq("VIDEO_DISABLED"));
    assertThat(job.sourceType()).isEqualTo(SourceType.VIDEO);
  }
}
