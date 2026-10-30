package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractionRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Cubre la cita por fragmento y el tope de tiempo del OCR (sugerencias PR #81). */
class RagVisualIndexerTest {

  private final UUID courseCohortId = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();

  private RagVisualIndexer indexer(OcrPort ocr, int chunkSize, Duration maxOcrDuration) {
    return new RagVisualIndexer(
        new RagVisualIndexer.Ports(
            mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort.class),
            mock(EmbeddingInvocationService.class),
            mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort.class),
            ocr,
            mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort.class)),
        new TextChunker(chunkSize, chunkSize / 5, 20),
        new RagVisualIndexer.Timeouts(Duration.ofMillis(100), maxOcrDuration),
        new RagMetrics());
  }

  private RagVisualIndexer indexerWith(ObjectStoragePort storage) {
    return new RagVisualIndexer(
        new RagVisualIndexer.Ports(
            mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort.class),
            mock(EmbeddingInvocationService.class),
            mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort.class),
            mock(OcrPort.class),
            storage),
        new TextChunker(200, 40, 20),
        new RagVisualIndexer.Timeouts(Duration.ofMillis(100), Duration.ZERO),
        new RagMetrics());
  }

  @Test
  void classifiesImageChunksAsFiguresWithTheStoredReference() {
    ObjectStoragePort storage = mock(ObjectStoragePort.class);
    when(storage.put(any(), any())).thenReturn(Optional.of("figure/doc/image.png"));
    RagVisualIndexer indexer = indexerWith(storage);
    List<DocumentChunk> chunks = new ArrayList<>();
    chunks.add(DocumentChunk.nuevo(courseCohortId, documentId, "foto.png", 1, 0, "texto"));

    indexer.classifyImageChunks(
        new RagVisualIndexer.Source(courseCohortId, documentId, "foto.png"),
        "image/png",
        new byte[] {1, 2, 3},
        chunks);

    assertThat(chunks)
        .allSatisfy(
            chunk -> {
              assertThat(chunk.pageType()).isEqualTo("FIGURE");
              assertThat(chunk.imageRef()).isEqualTo("figure/doc/image.png");
            });
    verify(storage).put(any(), eq("figure/" + documentId + "/image.png"));
  }

  @Test
  void aNonImageMaterialKeepsItsChunksUnclassified() {
    ObjectStoragePort storage = mock(ObjectStoragePort.class);
    RagVisualIndexer indexer = indexerWith(storage);
    List<DocumentChunk> chunks = new ArrayList<>();
    chunks.add(DocumentChunk.nuevo(courseCohortId, documentId, "apunte.pdf", 1, 0, "texto"));

    indexer.classifyImageChunks(
        new RagVisualIndexer.Source(courseCohortId, documentId, "apunte.pdf"),
        "application/pdf",
        new byte[] {1},
        chunks);

    assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.pageType()).isNull());
    verify(storage, never()).put(any(), any());
  }

  @Test
  void everySplitChunkFitsTheConfiguredSizeWithoutTheSourceHeader() {
    OcrPort ocr = mock(OcrPort.class);
    when(ocr.recognize(any(), eq(1), any())).thenReturn(Optional.of("palabra ".repeat(200)));
    RagVisualIndexer indexer = indexer(ocr, 200, Duration.ZERO);
    List<DocumentChunk> chunks = new ArrayList<>();

    boolean truncated =
        indexer.appendOcrChunks(
            new RagVisualIndexer.Source(courseCohortId, documentId, "apunte.pdf"),
            new byte[] {1},
            List.of(new RagPage(1, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 1600, 0.9)),
            chunks);

    // El OCR largo se fragmenta en varios chunks y ninguno lleva el encabezado
    // [Fuente: ...] horneado (SDD 09, D3): la fuente vive en el chunk.
    assertThat(truncated).isFalse();
    assertThat(chunks).hasSizeGreaterThan(1);
    assertThat(chunks)
        .allSatisfy(chunk -> assertThat(chunk.contentText()).doesNotStartWith("[Fuente:"));
    assertThat(chunks)
        .allSatisfy(chunk -> assertThat(chunk.contentText().length()).isLessThanOrEqualTo(200));
  }

  @Test
  void stopsOcrOnceTheBudgetIsExhausted() throws InterruptedException {
    OcrPort ocr = mock(OcrPort.class);
    when(ocr.recognize(any(), eq(1), any()))
        .thenAnswer(
            invocation -> {
              Thread.sleep(5);
              return Optional.of("texto de la primera escaneada");
            });
    when(ocr.recognize(any(), eq(2), any())).thenReturn(Optional.of("texto de la segunda escaneada"));
    RagVisualIndexer indexer = indexer(ocr, 1000, Duration.ofMillis(1));
    List<DocumentChunk> chunks = new ArrayList<>();

    boolean truncated =
        indexer.appendOcrChunks(
            new RagVisualIndexer.Source(courseCohortId, documentId, "a.pdf"),
            new byte[] {1},
            List.of(
                new RagPage(1, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 30, 0.9),
                new RagPage(2, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 30, 0.9)),
            chunks);

    assertThat(truncated).isTrue();
    verify(ocr).recognize(any(), eq(1), any());
    verify(ocr, never()).recognize(any(), eq(2), any());
  }

  @Test
  void aPageThatTimesOutInsideTheOcrMarksTheDocumentTruncated() {
    OcrPort ocr = mock(OcrPort.class);
    when(ocr.recognize(any(), eq(1), any()))
        .thenAnswer(
            invocation -> {
              Thread.sleep(20);
              return Optional.empty();
            });
    RagVisualIndexer indexer = indexer(ocr, 1000, Duration.ofMillis(5));
    List<DocumentChunk> chunks = new ArrayList<>();

    boolean truncated =
        indexer.appendOcrChunks(
            new RagVisualIndexer.Source(courseCohortId, documentId, "a.pdf"),
            new byte[] {1},
            List.of(
                new RagPage(1, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 30, 0.9),
                new RagPage(2, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 30, 0.9)),
            chunks);

    assertThat(truncated).isTrue();
    assertThat(chunks).isEmpty();
    verify(ocr, never()).recognize(any(), eq(2), any());
  }

  @Test
  void aBlankPageWithBudgetToSpareIsNotTruncated() {
    OcrPort ocr = mock(OcrPort.class);
    when(ocr.recognize(any(), eq(1), any())).thenReturn(Optional.empty());
    RagVisualIndexer indexer = indexer(ocr, 1000, Duration.ofMinutes(5));

    boolean truncated =
        indexer.appendOcrChunks(
            new RagVisualIndexer.Source(courseCohortId, documentId, "a.pdf"),
            new byte[] {1},
            List.of(new RagPage(1, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 30, 0.9)),
            new ArrayList<>());

    assertThat(truncated).isFalse();
  }

  @Test
  void anUnavailableOcrDegradesScannedPagesAndIsReported() {
    OcrPort ocr = mock(OcrPort.class);
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(false);
    when(ocr.unavailableReason()).thenReturn(OcrPort.UNAVAILABLE_DATA_PATH_MISSING);
    RagMetrics metrics = mock(RagMetrics.class);
    RagVisualIndexer indexer =
        new RagVisualIndexer(
            new RagVisualIndexer.Ports(
                mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort.class),
                mock(EmbeddingInvocationService.class),
                mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort.class),
                ocr,
                mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort.class)),
            new TextChunker(200, 40, 20),
            new RagVisualIndexer.Timeouts(Duration.ofMillis(100), Duration.ZERO),
            metrics);
    List<DocumentChunk> chunks = new ArrayList<>();

    boolean truncated =
        indexer.appendOcrChunks(
            new RagVisualIndexer.Source(courseCohortId, documentId, "apunte.pdf"),
            new byte[] {1},
            List.of(new RagPage(1, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 1600, 0.9)),
            chunks);

    // Quedaron escaneadas sin reconocer: el resultado es incompleto.
    assertThat(truncated).isTrue();
    assertThat(chunks).isEmpty();
    verify(ocr, never()).recognize(any(), anyInt(), any());
    verify(metrics).recordOcrUnavailable(OcrPort.UNAVAILABLE_DATA_PATH_MISSING);
  }

  @Test
  void anUnavailableOcrIsNotReportedWithoutScannedPages() {
    OcrPort ocr = mock(OcrPort.class);
    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(false);
    RagMetrics metrics = mock(RagMetrics.class);
    RagVisualIndexer indexer =
        new RagVisualIndexer(
            new RagVisualIndexer.Ports(
                mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort.class),
                mock(EmbeddingInvocationService.class),
                mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort.class),
                ocr,
                mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort.class)),
            new TextChunker(200, 40, 20),
            new RagVisualIndexer.Timeouts(Duration.ofMillis(100), Duration.ZERO),
            metrics);

    boolean truncated =
        indexer.appendOcrChunks(
            new RagVisualIndexer.Source(courseCohortId, documentId, "apunte.pdf"),
            new byte[] {1},
            List.of(new RagPage(1, PageType.TEXT, ExtractionRoute.TEXT, 100, 0.0)),
            new ArrayList<>());

    assertThat(truncated).isFalse();
    verify(metrics, never()).recordOcrUnavailable(any());
    verify(ocr, never()).recognize(any(), anyInt(), any());
  }

  private RagVisualIndexer diagramIndexer(DiagramDetectionPort detector, int chunkSize,
      RagMetrics metrics) {
    return new RagVisualIndexer(
        new RagVisualIndexer.Ports(
            detector,
            mock(EmbeddingInvocationService.class),
            mock(ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort.class),
            mock(OcrPort.class),
            mock(ObjectStoragePort.class)),
        new TextChunker(chunkSize, chunkSize / 5, 20),
        new RagVisualIndexer.Timeouts(Duration.ofMillis(100), Duration.ZERO),
        metrics);
  }

  private static DiagramDecodeResult diagram(int index, String title, String interpretation) {
    return new DiagramDecodeResult(
        index,
        1,
        new DiagramDecodeResult.DiagramClassification(title, "FLUJO"),
        interpretation,
        "graph TD\n  A-->B",
        List.of());
  }

  private static ImageDetection image(int index) {
    return new ImageDetection(index, 1, new ImageDetection.Size(10, 10), "png", null, null);
  }

  @Test
  void aDiagramChunkHasNoSourceHeaderAndFitsTheConfiguredSize() {
    DiagramDetectionPort detector = mock(DiagramDetectionPort.class);
    when(detector.detectImages(any())).thenReturn(List.of(image(0)));
    when(detector.decodeDiagram(any(), eq(0)))
        .thenReturn(diagram(0, "Flujo", "La interpretación explica el recorrido completo. ".repeat(20)));
    RagVisualIndexer indexer = diagramIndexer(detector, 200, new RagMetrics());
    List<DocumentChunk> chunks = new ArrayList<>();

    indexer.appendDiagramChunks(courseCohortId, documentId, "apunte.pdf", new byte[] {1}, chunks);

    assertThat(chunks).hasSizeGreaterThan(1);
    assertThat(chunks)
        .allSatisfy(chunk -> {
          assertThat(chunk.contentText()).doesNotStartWith("[Fuente:");
          assertThat(chunk.contentText().length()).isLessThanOrEqualTo(200);
          assertThat(chunk.pageType()).isEqualTo("DIAGRAM");
        });
    for (int i = 0; i < chunks.size(); i++) {
      assertThat(chunks.get(i).chunkIndex()).isEqualTo(i);
    }
  }

  @Test
  void twoDecodedImagesWithTheSameContentProduceOneChunkGroup() {
    DiagramDetectionPort detector = mock(DiagramDetectionPort.class);
    when(detector.detectImages(any())).thenReturn(List.of(image(0), image(1)));
    DiagramDecodeResult same = diagram(0, "Flujo", "El mismo diagrama decodificado dos veces.");
    when(detector.decodeDiagram(any(), eq(0))).thenReturn(same);
    when(detector.decodeDiagram(any(), eq(1))).thenReturn(same);
    RagMetrics metrics = mock(RagMetrics.class);
    RagVisualIndexer indexer = diagramIndexer(detector, 1000, metrics);
    List<DocumentChunk> chunks = new ArrayList<>();

    indexer.appendDiagramChunks(courseCohortId, documentId, "apunte.pdf", new byte[] {1}, chunks);

    assertThat(chunks).hasSize(1);
    verify(metrics).recordVisualDuplicateDiscarded();
  }

  @Test
  void theSameFigureAndPageKeepsOnlyTheLongestVersion() {
    DiagramDetectionPort detector = mock(DiagramDetectionPort.class);
    when(detector.detectImages(any())).thenReturn(List.of(image(0), image(1)));
    when(detector.decodeDiagram(any(), eq(0)))
        .thenReturn(diagram(0, "Flujo de inscripción", "Versión corta del diagrama."));
    when(detector.decodeDiagram(any(), eq(1)))
        .thenReturn(diagram(1, "Flujo de inscripción",
            "Versión más larga del diagrama que corrige el ruido de OCR y explica mejor el proceso."));
    RagMetrics metrics = mock(RagMetrics.class);
    RagVisualIndexer indexer = diagramIndexer(detector, 1000, metrics);
    List<DocumentChunk> chunks = new ArrayList<>();

    indexer.appendDiagramChunks(courseCohortId, documentId, "apunte.pdf", new byte[] {1}, chunks);

    assertThat(chunks).hasSize(1);
    assertThat(chunks.get(0).contentText()).contains("Versión más larga");
    verify(metrics).recordVisualDuplicateDiscarded();
  }

  @Test
  void aNearlyDuplicateWithoutIdentityIsReportedButNotDeleted() {
    DiagramDetectionPort detector = mock(DiagramDetectionPort.class);
    when(detector.detectImages(any())).thenReturn(List.of(image(0), image(1)));
    String base = java.util.stream.IntStream.range(0, 80)
        .mapToObj(i -> "palabra" + i).collect(java.util.stream.Collectors.joining(" "));
    String almost = java.util.stream.IntStream.range(0, 80)
        .mapToObj(i -> i == 0 ? "otra" : "palabra" + i).collect(java.util.stream.Collectors.joining(" "));
    when(detector.decodeDiagram(any(), eq(0))).thenReturn(diagram(0, "Figura A", base));
    when(detector.decodeDiagram(any(), eq(1))).thenReturn(diagram(1, "Figura B", almost));
    RagMetrics metrics = mock(RagMetrics.class);
    RagVisualIndexer indexer = diagramIndexer(detector, 5000, metrics);
    List<DocumentChunk> chunks = new ArrayList<>();

    indexer.appendDiagramChunks(courseCohortId, documentId, "apunte.pdf", new byte[] {1}, chunks);

    assertThat(chunks).hasSize(2);
    verify(metrics).recordVisualNearDuplicate();
    verify(metrics, never()).recordVisualDuplicateDiscarded();
  }

  @Test
  void aNonPositiveBudgetNeverExhausts() {
    RagVisualIndexer indexer = indexer(mock(OcrPort.class), 200, Duration.ZERO);

    assertThat(indexer.budgetExhausted(Long.MAX_VALUE)).isFalse();
  }

  @Test
  void anExhaustedBudgetIsReportedAsExpiredAndNeverAsUnlimited() {
    RagVisualIndexer indexer = indexer(mock(OcrPort.class), 200, Duration.ofMillis(50));

    // El OCR empezó hace 10 s: el presupuesto restante ya se agotó. Se informa
    // ZERO (agotado) y nunca se omite el plazo: OcrBudget lee "sin tope" como
    // otro estado distinto.
    var agotado =
        indexer.remainingOcrBudget(System.nanoTime() - Duration.ofSeconds(10).toNanos());
    assertThat(agotado).isPresent();
    assertThat(agotado.get()).isZero();

    // Sin tope configurado el estado es "vacío", no ZERO.
    var sinTope =
        indexer(mock(OcrPort.class), 200, Duration.ZERO)
            .remainingOcrBudget(System.nanoTime() - Duration.ofSeconds(10).toNanos());
    assertThat(sinTope).isEmpty();

    // Con presupuesto vivo, el plazo que queda es positivo.
    var vivo = indexer.remainingOcrBudget(System.nanoTime());
    assertThat(vivo).isPresent();
    assertThat(vivo.get()).isPositive();
  }
}
