package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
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
  void everySplitChunkKeepsTheCitationHeader() {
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

    // El OCR largo se fragmenta en varios chunks; cada uno debe conservar su
    // encabezado de cita, no solo el primero (sugerencia PR #81).
    assertThat(truncated).isFalse();
    assertThat(chunks).hasSizeGreaterThan(1);
    assertThat(chunks)
        .allSatisfy(
            chunk ->
                assertThat(chunk.contentText())
                    .startsWith("[Fuente: \"apunte.pdf\" | Pág. 1 | OCR]\n"));
    // B4: el encabezado se reserva al fragmentar, así que el chunk final no
    // supera el tamaño configurado (200).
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
