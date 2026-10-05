package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class Tess4jOcrAdapterTest {

  private byte[] minimalPdf() throws IOException {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        stream.newLineAtOffset(50, 700);
        stream.showText("texto");
        stream.endText();
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }

  @Test
  void disabledOcrReturnsEmpty() throws Exception {
    assertThat(new Tess4jOcrAdapter(false, "spa", "").recognize(minimalPdf(), 1)).isEmpty();
  }

  @Test
  void invalidInputsReturnEmpty() {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "");
    assertThat(adapter.recognize(null, 1)).isEmpty();
    assertThat(adapter.recognize(new byte[0], 1)).isEmpty();
    assertThat(adapter.recognize(new byte[] {1, 2, 3}, 0)).isEmpty();
  }

  @Test
  void anOutOfRangePageReturnsEmpty() throws Exception {
    assertThat(new Tess4jOcrAdapter(true, "spa", "").recognize(minimalPdf(), 5)).isEmpty();
  }

  @Test
  void aMissingNativeLibraryDegradesWithoutThrowing() throws Exception {
    // Sin tesseract-ocr instalado, el adaptador debe degradar a vacío, no romper.
    assertThat(new Tess4jOcrAdapter(true, "spa", "").recognize(minimalPdf(), 1)).isEmpty();
  }
}
