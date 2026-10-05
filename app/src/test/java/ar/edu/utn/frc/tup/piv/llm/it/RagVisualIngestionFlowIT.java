package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagPageRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** E2E de ingesta visual (HU #3989, tarea 3998): un PDF mixto (texto + escaneada
 * + tabla) se clasifica por página, persiste rag_pages y agrega chunks. */
class RagVisualIngestionFlowIT extends AbstractIntegrationIT {

  @Autowired RagIngestionService ingestion;
  @Autowired RagPageRepository pages;

  private final CallerIdentity actor =
      new CallerIdentity("practice-service", UUID.randomUUID(), null, null);

  @Test
  void aMixedPdfIsClassifiedPageByPage() throws Exception {
    UUID cohort = UUID.randomUUID();

    RagDocument document =
        ingestion.upload(cohort, "mixto.pdf", mixedPdf(), UUID.randomUUID(), actor);

    assertThat(
            pages.findByDocument(document.id()).stream()
                .map(page -> page.pageType())
                .toList())
        .containsExactly(PageType.TEXT, PageType.SCANNED_TEXT, PageType.TABLE);
  }

  private byte[] mixedPdf() throws IOException {
    try (PDDocument document = new PDDocument()) {
      textPage(document, "Contenido de texto de la primera pagina con longitud suficiente.");
      imageOnlyPage(document);
      tablePage(document);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }

  private void textPage(PDDocument document, String text) throws IOException {
    PDPage page = new PDPage();
    document.addPage(page);
    try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
      stream.beginText();
      stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
      stream.newLineAtOffset(50, 700);
      stream.showText(text);
      stream.endText();
    }
  }

  private void imageOnlyPage(PDDocument document) throws IOException {
    PDPage page = new PDPage();
    document.addPage(page);
    BufferedImage image = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
    var graphics = image.createGraphics();
    graphics.setColor(Color.LIGHT_GRAY);
    graphics.fillRect(0, 0, 600, 800);
    graphics.dispose();
    var xobject = LosslessFactory.createFromImage(document, image);
    try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
      stream.drawImage(xobject, 50, 50);
    }
  }

  private void tablePage(PDDocument document) throws IOException {
    PDPage page = new PDPage();
    document.addPage(page);
    float[] columns = {100, 300, 500};
    float[] rows = {400, 500, 600};
    try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
      for (float y : rows) {
        stream.moveTo(columns[0], y);
        stream.lineTo(columns[columns.length - 1], y);
        stream.stroke();
      }
      for (float x : columns) {
        stream.moveTo(x, rows[0]);
        stream.lineTo(x, rows[rows.length - 1]);
        stream.stroke();
      }
      PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
      cell(stream, font, "A", 150, 540);
      cell(stream, font, "B", 350, 540);
      cell(stream, font, "C", 150, 440);
      cell(stream, font, "D", 350, 440);
    }
  }

  private void cell(PDPageContentStream stream, PDType1Font font, String text, float x, float y)
      throws IOException {
    stream.beginText();
    stream.setFont(font, 12);
    stream.newLineAtOffset(x, y);
    stream.showText(text);
    stream.endText();
  }
}
