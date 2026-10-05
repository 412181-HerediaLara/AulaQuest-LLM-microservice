package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;

class PdfPageSignalExtractorTest {

  private final PdfPageSignalExtractor extractor =
      new PdfPageSignalExtractor(
          PdfPageSignalExtractor.DEFAULT_MIN_IMAGE_AREA, pdfBytes -> java.util.List.of());

  @Test
  void aTextOnlyPdfHasNoImageCoverage() throws Exception {
    List<PageSignals> signals = extractor.extract(pdfWithText("solo texto de una pagina"));

    assertThat(signals).hasSize(1);
    assertThat(signals.get(0).imageAreaRatio()).isZero();
    assertThat(signals.get(0).hasTables()).isFalse();
    assertThat(signals.get(0).hasDiagram()).isFalse();
  }

  @Test
  void anImageOnlyPageHasNonZeroCoverage() throws Exception {
    List<PageSignals> signals = extractor.extract(pdfWithImageOnlyPage(600, 800));

    assertThat(signals).hasSize(1);
    assertThat(signals.get(0).imageAreaRatio()).isGreaterThan(0.0);
  }

  @Test
  void aSmallDecorativeImageDoesNotCountAsCoverage() throws Exception {
    List<PageSignals> signals = extractor.extract(pdfWithImageOnlyPage(40, 30));

    assertThat(signals).hasSize(1);
    assertThat(signals.get(0).imageAreaRatio()).isZero();
  }

  @Test
  void aHighResolutionImageDrawnSmallDoesNotCountAsDominant() throws Exception {
    // 4000x3000 px dibujados en 40x30 puntos: la cobertura debe medir el área
    // dibujada (matriz de transformación), no los píxeles del recurso.
    List<PageSignals> signals = extractor.extract(pdfWithImageDrawnAt(4000, 3000, 40f, 30f));

    assertThat(signals).hasSize(1);
    assertThat(signals.get(0).imageAreaRatio()).isZero();
  }

  @Test
  void aPageWithTablesIsMarkedAsTable() throws Exception {
    PdfPageSignalExtractor withTables =
        new PdfPageSignalExtractor(
            PdfPageSignalExtractor.DEFAULT_MIN_IMAGE_AREA,
            pdfBytes ->
                List.of(
                    new ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedTable(
                        1, List.of(List.of("a", "b")), "| a | b |")));

    List<PageSignals> signals = withTables.extract(pdfWithText("una tabla"));

    assertThat(signals).hasSize(1);
    assertThat(signals.get(0).hasTables()).isTrue();
  }

  @Test
  void nonPdfOrInvalidBytesYieldNoSignals() {
    assertThat(extractor.extract(null)).isEmpty();
    assertThat(extractor.extract(new byte[0])).isEmpty();
    assertThat(extractor.extract("no soy un pdf".getBytes())).isEmpty();
    assertThat(extractor.extract(new byte[] {1, 2, 3, 4})).isEmpty();
  }

  private byte[] pdfWithText(String text) throws IOException {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        stream.newLineAtOffset(50, 700);
        stream.showText(text);
        stream.endText();
      }
      return save(document);
    }
  }

  private byte[] pdfWithImageOnlyPage(int width, int height) throws IOException {
    return pdfWithImageDrawnAt(width, height, width, height);
  }

  private byte[] pdfWithImageDrawnAt(
      int pixelWidth, int pixelHeight, float drawnWidth, float drawnHeight) throws IOException {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      BufferedImage image = new BufferedImage(pixelWidth, pixelHeight, BufferedImage.TYPE_INT_RGB);
      var graphics = image.createGraphics();
      graphics.setColor(Color.LIGHT_GRAY);
      graphics.fillRect(0, 0, pixelWidth, pixelHeight);
      graphics.dispose();
      var xobject = LosslessFactory.createFromImage(document, image);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.drawImage(xobject, 50, 50, drawnWidth, drawnHeight);
      }
      return save(document);
    }
  }

  private byte[] save(PDDocument document) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    document.save(out);
    return out.toByteArray();
  }
}
