package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HelpPdfExtractorTest {

  private HelpPdfExtractor extractor;

  @BeforeEach
  void setUp() {
    extractor = new HelpPdfExtractor();
  }

  @Test
  void extractPagesSuccessfullyExtractsTextFromMultiplePages() throws IOException {
    byte[] pdfBytes = createPdfWithPages("Bienvenido a la plataforma.", "Paso 1: Crear curso.");

    List<HelpExtractedPage> pages = extractor.extractPages(pdfBytes);

    assertThat(pages).hasSize(2);
    assertThat(pages.get(0).pageNumber()).isEqualTo(1);
    assertThat(pages.get(0).text()).contains("Bienvenido a la plataforma.");
    assertThat(pages.get(1).pageNumber()).isEqualTo(2);
    assertThat(pages.get(1).text()).contains("Paso 1: Crear curso.");
  }

  @Test
  void coverTextIsTheFirstPageOnly() throws IOException {
    byte[] pdfBytes = createPdfWithPages("MANUAL DE AYUDA PARA GESTORES", "Segunda página.");

    assertThat(extractor.coverText(pdfBytes)).contains("MANUAL DE AYUDA PARA GESTORES").doesNotContain("Segunda");
  }

  @Test
  void coverTextRejectsAPdfThatCannotBeRead() {
    byte[] broken = "%PDF-1.4 roto".getBytes();

    assertThatThrownBy(() -> extractor.coverText(broken))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("No se pudo leer");
  }

  @Test
  void coverTextTurnsAnUncheckedPdfboxFailureIntoAValidationError() {
    assertThatThrownBy(() -> extractor.coverText(null))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("No se pudo leer");
  }

  @Test
  void extractPagesRejectsNullOrEmptyBytes() {
    assertThatThrownBy(() -> extractor.extractPages(null))
        .isInstanceOf(HelpPdfValidationException.class);
    assertThatThrownBy(() -> extractor.extractPages(new byte[0]))
        .isInstanceOf(HelpPdfValidationException.class);
    assertThatThrownBy(() -> extractor.extractPages(new byte[] {1, 2, 3}))
        .isInstanceOf(HelpPdfValidationException.class);
  }

  @Test
  void extractPagesRejectsBytesWithoutPdfMagic() {
    byte[] nonPdf = "Este archivo no es un pdf valido pero tiene mas de cuatro bytes".getBytes();
    assertThatThrownBy(() -> extractor.extractPages(nonPdf))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("%PDF");
  }

  @Test
  void extractPagesThrowsExtractionExceptionWhenPdfHasNoExtractableText() throws IOException {
    // PDF con páginas en blanco (sin texto digital, simula escaneo)
    byte[] emptyPdf = createBlankPdf();

    assertThatThrownBy(() -> extractor.extractPages(emptyPdf))
        .isInstanceOf(HelpPdfExtractionException.class);
  }

  @Test
  void extractPagesRejectsPdfOverThePageCap() throws IOException {
    String[] texts = new String[HelpPdfExtractor.MAX_PAGES + 1];
    java.util.Arrays.fill(texts, "x");
    byte[] big = createPdfWithPages(texts);

    assertThatThrownBy(() -> extractor.extractPages(big))
        .isInstanceOf(HelpPdfValidationException.class)
        .hasMessageContaining("páginas");
  }

  private byte[] createPdfWithPages(String... pageTexts) throws IOException {
    try (PDDocument document = new PDDocument()) {
      var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
      for (String text : pageTexts) {
        PDPage page = new PDPage();
        document.addPage(page);
        try (PDPageContentStream contentStream = new PDPageContentStream(document, page)) {
          contentStream.beginText();
          contentStream.setFont(font, 12);
          contentStream.newLineAtOffset(50, 700);
          contentStream.showText(text);
          contentStream.endText();
        }
      }
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      document.save(baos);
      return baos.toByteArray();
    }
  }

  private byte[] createBlankPdf() throws IOException {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      ByteArrayOutputStream baos = new ByteArrayOutputStream();
      document.save(baos);
      return baos.toByteArray();
    }
  }
}
