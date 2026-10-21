package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IngestionQualityEvaluatorTest {

  private final IngestionQualityEvaluator evaluator =
      new IngestionQualityEvaluator(new QualityThresholds(100, 0.05, 0.10));

  private List<ExtractedPage> pages(String... texts) {
    return List.of(
        java.util.stream.IntStream.range(0, texts.length)
            .mapToObj(i -> new ExtractedPage(i + 1, texts[i]))
            .toArray(ExtractedPage[]::new));
  }

  private DocumentChunk chunk(int pageNumber, String text) {
    return DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "material.pdf", pageNumber, 0, text);
  }

  @Test
  void aWellExtractedDocumentPasses() {
    QualityReport report =
        evaluator.evaluate(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "c-1",
            1,
            pages("a".repeat(500), "b".repeat(500)));

    assertThat(report.passed()).isTrue();
    assertThat(report.pages()).isEqualTo(2);
    assertThat(report.charsPerPageAvg()).isEqualTo(500.0);
    assertThat(report.thresholdValue()).isEqualTo(100);
  }

  @Test
  void aDocumentWithTooFewCharsPerPageFails() {
    QualityReport report =
        evaluator.evaluate(UUID.randomUUID(), UUID.randomUUID(), null, 1, pages("corto"));

    assertThat(report.passed()).isFalse();
  }

  @Test
  void anEmptyDocumentFails() {
    QualityReport report =
        evaluator.evaluate(UUID.randomUUID(), UUID.randomUUID(), null, 1, List.of());

    assertThat(report.passed()).isFalse();
    assertThat(report.pages()).isZero();
  }

  @Test
  void tooManyNonPrintableCharactersFail() {
    String noisy = "\u0000\u0001\u0002\u0003".repeat(200) + "a".repeat(300);

    QualityReport report =
        evaluator.evaluate(UUID.randomUUID(), UUID.randomUUID(), null, 1, pages(noisy));

    assertThat(report.nonPrintableRatio()).isGreaterThan(0.05);
    assertThat(report.passed()).isFalse();
  }

  @Test
  void tooManyPagesWithoutTextFail() {
    QualityReport report =
        evaluator.evaluate(
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            1,
            pages("a".repeat(400), "", "", ""));

    assertThat(report.pagesWithoutText()).isEqualTo(3);
    assertThat(report.passed()).isFalse();
  }

  @Test
  void aScannedPageRescuedByOcrNoLongerCountsAsWithoutText() {
    List<ExtractedPage> pages = pages("", "");
    List<DocumentChunk> chunks =
        List.of(
            chunk(1, "texto reconocido por OCR ".repeat(20)),
            chunk(2, "texto reconocido por OCR ".repeat(20)));

    QualityReport report =
        evaluator.evaluate(
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            1,
            IngestionQualityEvaluator.withIndexedText(pages, chunks));

    assertThat(report.pagesWithoutText()).isZero();
    assertThat(report.passed()).isTrue();
  }

  @Test
  void aPageWithOnlyATableOrDiagramChunkCountsAsIndexed() {
    List<ExtractedPage> pages = pages("", "texto original ".repeat(20));
    List<DocumentChunk> chunks = List.of(chunk(1, "| a | b |\n".repeat(20)));

    QualityReport report =
        evaluator.evaluate(
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            1,
            IngestionQualityEvaluator.withIndexedText(pages, chunks));

    assertThat(report.pagesWithoutText()).isZero();
  }

  @Test
  void aPageWithoutTextOrChunksStillCountsAsWithoutText() {
    List<ExtractedPage> pages = pages("", "texto ".repeat(200));

    QualityReport report =
        evaluator.evaluate(
            UUID.randomUUID(),
            UUID.randomUUID(),
            null,
            1,
            IngestionQualityEvaluator.withIndexedText(pages, List.of()));

    assertThat(report.pagesWithoutText()).isEqualTo(1);
  }

  @Test
  void anEmptyReportFailsBothTheCharsAndWithoutChunksRules() {
    QualityReport report =
        evaluator.evaluate(UUID.randomUUID(), UUID.randomUUID(), null, 1, List.of());

    assertThat(evaluator.failedRules(report))
        .contains("MIN_CHARS_PER_PAGE", "MAX_PAGES_WITHOUT_CHUNKS_RATIO");
  }

  @Test
  void withIndexedTextWithoutPagesReturnsEmpty() {
    assertThat(IngestionQualityEvaluator.withIndexedText(null, List.of(chunk(1, "texto")))).isEmpty();
  }

  @Test
  void aBlankChunkDoesNotRescueAPageWithoutText() {
    List<ExtractedPage> effective =
        IngestionQualityEvaluator.withIndexedText(pages(""), List.of(chunk(1, "   ")));

    assertThat(effective).containsExactly(new ExtractedPage(1, ""));
  }

  @Test
  void rejectsInvalidThresholds() {
    assertThatThrownBy(() -> new QualityThresholds(-1, 0.05, 0.10))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("minCharsPerPage");
    assertThatThrownBy(() -> new QualityThresholds(100, 1.5, 0.10))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("maxNonPrintableRatio");
    assertThatThrownBy(() -> new QualityThresholds(100, 0.05, Double.NaN))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("maxPagesWithoutChunksRatio");
  }
}
