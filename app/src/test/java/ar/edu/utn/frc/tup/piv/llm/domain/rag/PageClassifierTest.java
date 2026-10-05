package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PageClassifierTest {

  private static final double TEXT_THRESHOLD = 0.15;
  private static final double IMAGE_THRESHOLD = 0.30;

  private final PageClassifier classifier =
      new PageClassifier(TEXT_THRESHOLD, IMAGE_THRESHOLD);

  @Test
  void textHeavyPageIsClassifiedAsText() {
    PageEvidence evidence = new PageEvidence(1, 0.60, 0.05);

    PageClassification result = classifier.classify(evidence);

    assertThat(result.pageIndex()).isEqualTo(1);
    assertThat(result.pageType()).isEqualTo(PageType.TEXT);
    assertThat(result.extractionRoute()).isEqualTo(ExtractionRoute.TEXT);
  }

  @Test
  void imageOnlyPageIsClassifiedAsScannedTextForOcr() {
    PageEvidence evidence = new PageEvidence(2, 0.0, 0.80);

    PageClassification result = classifier.classify(evidence);

    assertThat(result.pageType()).isEqualTo(PageType.SCANNED_TEXT);
    assertThat(result.extractionRoute()).isEqualTo(ExtractionRoute.OCR);
  }

  @Test
  void textWithDominantImageIsClassifiedAsFigureForVision() {
    PageEvidence evidence = new PageEvidence(3, 0.40, 0.75);

    PageClassification result = classifier.classify(evidence);

    assertThat(result.pageType()).isEqualTo(PageType.FIGURE);
    assertThat(result.extractionRoute()).isEqualTo(ExtractionRoute.VISION);
  }

  @Test
  void blankPageWithoutImageStaysText() {
    PageEvidence evidence = new PageEvidence(4, 0.0, 0.0);

    PageClassification result = classifier.classify(evidence);

    assertThat(result.pageType()).isEqualTo(PageType.TEXT);
    assertThat(result.extractionRoute()).isEqualTo(ExtractionRoute.TEXT);
  }

  @Test
  void densityExactlyAtThresholdIsTreatedAsText() {
    PageEvidence evidence = new PageEvidence(5, TEXT_THRESHOLD, 0.10);

    assertThat(classifier.classify(evidence).pageType()).isEqualTo(PageType.TEXT);
  }

  @Test
  void imageRatioExactlyAtThresholdIsTreatedAsDominantImage() {
    PageEvidence evidence = new PageEvidence(6, 0.0, IMAGE_THRESHOLD);

    assertThat(classifier.classify(evidence).pageType()).isEqualTo(PageType.SCANNED_TEXT);
  }

  @Test
  void lowTextWithSubThresholdImageIsStillText() {
    PageEvidence evidence = new PageEvidence(7, 0.01, 0.10);

    assertThat(classifier.classify(evidence).pageType()).isEqualTo(PageType.TEXT);
  }

  @Test
  void customThresholdsAreHonoured() {
    PageClassifier strict = new PageClassifier(0.50, 0.90);

    assertThat(strict.classify(new PageEvidence(1, 0.40, 0.95)).pageType())
        .isEqualTo(PageType.SCANNED_TEXT);
    assertThat(strict.classify(new PageEvidence(1, 0.60, 0.95)).pageType())
        .isEqualTo(PageType.FIGURE);
    assertThat(strict.classify(new PageEvidence(1, 0.40, 0.80)).pageType())
        .isEqualTo(PageType.TEXT);
  }

  @Test
  void rejectsThresholdsOutsideTheUnitRange() {
    assertThatThrownBy(() -> new PageClassifier(-0.1, 0.3))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("textDensityThreshold");
    assertThatThrownBy(() -> new PageClassifier(0.2, 1.5))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatioThreshold");
  }

  @Test
  void rejectsMissingEvidence() {
    assertThatThrownBy(() -> classifier.classify(null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("evidence");
  }

  @Test
  void classificationFromTextUsesTheDerivedDensity() {
    String fullPage = "x".repeat(PageEvidence.FULL_PAGE_TEXT_CHARS);

    PageClassification scanned = classifier.classify(PageEvidence.fromText(8, "", 0.90));
    PageClassification text = classifier.classify(PageEvidence.fromText(8, fullPage, 0.10));

    assertThat(scanned.pageType()).isEqualTo(PageType.SCANNED_TEXT);
    assertThat(text.pageType()).isEqualTo(PageType.TEXT);
  }

  @Test
  void aDetectedTableTakesPrecedenceOverEveryOtherSignal() {
    PageEvidence evidence = new PageEvidence(1, 0.90, 0.95, true, true);

    PageClassification result = classifier.classify(evidence);

    assertThat(result.pageType()).isEqualTo(PageType.TABLE);
    assertThat(result.extractionRoute()).isEqualTo(ExtractionRoute.TABLE_EXTRACTION);
  }

  @Test
  void aScannedPageWithTableShapedBoxesStillRoutesToOcr() {
    // Una imagen dominante sin texto que un detector de grilla marcaría como
    // tabla no debe perder el OCR: la grilla es un falso positivo de la imagen.
    PageEvidence evidence = new PageEvidence(1, 0.0, 0.80, true, false);

    PageClassification result = classifier.classify(evidence);

    assertThat(result.pageType()).isEqualTo(PageType.SCANNED_TEXT);
    assertThat(result.extractionRoute()).isEqualTo(ExtractionRoute.OCR);
  }

  @Test
  void aDetectedDiagramIsClassifiedForVision() {
    PageEvidence evidence = new PageEvidence(1, 0.50, 0.10, false, true);

    PageClassification result = classifier.classify(evidence);

    assertThat(result.pageType()).isEqualTo(PageType.DIAGRAM);
    assertThat(result.extractionRoute()).isEqualTo(ExtractionRoute.VISION);
  }

  @Test
  void rejectsStrictlyNonNumericThresholds() {
    assertThatThrownBy(() -> new PageClassifier(Double.NaN, 0.3))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("textDensityThreshold");
    assertThatThrownBy(() -> new PageClassifier(0.2, Double.POSITIVE_INFINITY))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("imageAreaRatioThreshold");
  }
}
