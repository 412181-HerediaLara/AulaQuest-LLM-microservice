package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIndexer;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pruebas unitarias de procesamiento de secciones teóricas en RagIngestionJobWorker (SDD 10).
 */
class RagIngestionJobWorkerSectionTest {

  private static final UUID COHORT = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID ORG = UUID.fromString("00000000-0000-0000-0000-000000000002");
  private static final List<Long> BACKOFF = List.of(100L);

  private final RagIngestionWorkerQueuePort jobs = mock(RagIngestionWorkerQueuePort.class);
  private final RagMaterialIndexer ingestion = mock(RagMaterialIndexer.class);
  private final UrlExtractionPort urlExtraction = mock(UrlExtractionPort.class);
  private final CourseContentPort courseContent = mock(CourseContentPort.class);
  private final ObjectDownloadPort objectDownload = mock(ObjectDownloadPort.class);
  private final MaterialStagingPort staging = mock(MaterialStagingPort.class);
  private final VideoTranscriptPort videoTranscript = mock(VideoTranscriptPort.class);
  private final DocumentExtractionPort documentExtraction = mock(DocumentExtractionPort.class);
  private final DiagramDetectionPort diagramDetection = mock(DiagramDetectionPort.class);
  private final OcrPort ocr = mock(OcrPort.class);
  private final MarkdownExtractionPort markdownExtraction = mock(MarkdownExtractionPort.class);
  private final HtmlDocumentExtractionPort htmlExtraction = mock(HtmlDocumentExtractionPort.class);
  private final RepositoryExtractionPort repositoryExtraction = mock(RepositoryExtractionPort.class);
  private final RagIngestionFailureReporter failures = mock(RagIngestionFailureReporter.class);
  private final RagMetrics metrics = mock(RagMetrics.class);

  private RagIngestionJobWorker worker;

  @BeforeEach
  void setUp() {
    worker = newWorker(true);
  }

  private RagIngestionJobWorker newWorker(boolean withExtractors) {
    RagIngestionJobWorker.Extractors.Documents docs = withExtractors
        ? new RagIngestionJobWorker.Extractors.Documents(
            documentExtraction, diagramDetection, ocr, markdownExtraction, htmlExtraction)
        : new RagIngestionJobWorker.Extractors.Documents(
            documentExtraction, diagramDetection, ocr, null, null);

    RagIngestionJobWorker.Dependencies dependencies =
        new RagIngestionJobWorker.Dependencies(
            jobs,
            ingestion,
            new RagIngestionJobWorker.Extractors(
                urlExtraction,
                new RagIngestionJobWorker.Extractors.Downloads(
                    courseContent, objectDownload, staging, id -> Optional.of(ORG)),
                videoTranscript,
                docs,
                repositoryExtraction),
            failures,
            metrics);

    RagIngestionJobWorker.Options options =
        new RagIngestionJobWorker.Options(
            true, 50_000_000L, Clock.systemUTC(), List.of(Duration.ofMillis(100)), Duration.ofMillis(2000));

    return new RagIngestionJobWorker(dependencies, options, Duration.ofMinutes(15), 4);
  }

  /** El extractor antepone el BOM UTF-8 para que Jsoup no reinterprete el charset. */
  private static byte[] utf8WithBom(String html) {
    byte[] body = html.getBytes(StandardCharsets.UTF_8);
    byte[] out = new byte[body.length + 3];
    out[0] = (byte) 0xEF;
    out[1] = (byte) 0xBB;
    out[2] = (byte) 0xBF;
    System.arraycopy(body, 0, out, 3, body.length);
    return out;
  }

  private RagIngestionJob sectionJob(UUID jobId, String format, String content) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(jobId, COHORT),
        new RagIngestionJob.Source(
            "sec-1",
            SourceType.SECTION,
            null,
            null,
            1,
            new RagIngestionJob.Correlation("trace-1", "req-1"),
            null,
            null,
            null,
            "Seccion 1",
            content == null ? 0L : (long) content.length(),
            "Unidad 1",
            "Tema 1",
            "es",
            null,
            null,
            null,
            null,
            UUID.randomUUID()),
        new RagIngestionJob.Progress(
            RagJobState.QUEUED, 0, null, null, OffsetDateTime.now(), OffsetDateTime.now()),
        ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent.of(content, format));
  }

  @Test
  void htmlSectionIsExtractedAndIngested() {
    UUID jobId = UUID.randomUUID();
    String html = "<h2>Conceptos</h2><p>Texto de prueba</p>";
    RagIngestionJob job = sectionJob(jobId, "HTML", html);

    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "Conceptos\n\nTexto de prueba"));
    when(htmlExtraction.extract(utf8WithBom(html))).thenReturn(pages);

    RagDocument document = mock(RagDocument.class);
    when(document.active()).thenReturn(true);
    when(ingestion.ingestText(eq(job), eq(pages), any())).thenReturn(new RagMaterialIndexer.Indexed(document, 1));
    when(failures.completeAndReport(eq(job), eq(document), eq(1))).thenReturn(true);

    worker.processNext();

    verify(htmlExtraction).extract(utf8WithBom(html));
    verify(ingestion).ingestText(eq(job), eq(pages), any());
    verify(failures).completeAndReport(eq(job), eq(document), eq(1));
  }

  @Test
  void markdownSectionIsExtractedAndIngested() {
    UUID jobId = UUID.randomUUID();
    String md = "# Conceptos\n\nTexto markdown";
    RagIngestionJob job = sectionJob(jobId, "MARKDOWN", md);

    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "Conceptos\n\nTexto markdown"));
    when(markdownExtraction.extract(md, null, null)).thenReturn(pages);

    RagDocument document = mock(RagDocument.class);
    when(document.active()).thenReturn(true);
    when(ingestion.ingestText(eq(job), eq(pages), any())).thenReturn(new RagMaterialIndexer.Indexed(document, 1));
    when(failures.completeAndReport(eq(job), eq(document), eq(1))).thenReturn(true);

    worker.processNext();

    verify(markdownExtraction).extract(md, null, null);
    verify(ingestion).ingestText(eq(job), eq(pages), any());
    verify(failures).completeAndReport(eq(job), eq(document), eq(1));
  }

  @Test
  void emptySectionFailsWithQualityCheckFailed() {
    UUID jobId = UUID.randomUUID();
    RagIngestionJob job = sectionJob(jobId, "HTML", "   ");

    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());

    worker.processNext();

    verify(failures).reportFailed(
        eq(job), anyInt(), any(), eq(RagIngestionJobWorker.QUALITY_BELOW_THRESHOLD));
  }

  @Test
  void sectionProducingZeroPagesFailsWithQualityCheckFailed() {
    UUID jobId = UUID.randomUUID();
    RagIngestionJob job = sectionJob(jobId, "HTML", "<div><br></div>");

    when(jobs.claimNextQueued()).thenReturn(Optional.of(job)).thenReturn(Optional.empty());
    when(htmlExtraction.extract(any())).thenReturn(List.of());

    worker.processNext();

    verify(failures).reportFailed(
        eq(job), anyInt(), any(), eq(RagIngestionJobWorker.QUALITY_BELOW_THRESHOLD));
  }
}
