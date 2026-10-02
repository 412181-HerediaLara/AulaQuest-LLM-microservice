package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.Test;

class TikaDocumentExtractionAdapterTest {
  private final TikaDocumentExtractionAdapter adapter = new TikaDocumentExtractionAdapter();

  @Test
  void extractsTheTextOfEachPageWithItsPageNumber() throws Exception {
    byte[] pdf = pdfWithText("Docker comparte el kernel del sistema anfitrión.");

    var extracted = adapter.extractTextWithPages(pdf);

    assertThat(extracted.totalPages()).isEqualTo(1);
    assertThat(extracted.pages()).hasSize(1);
    assertThat(extracted.pages().get(0).pageNumber()).isEqualTo(1);
    assertThat(extracted.pages().get(0).text()).contains("Docker comparte el kernel");
    assertThat(extracted.fullText()).contains("Docker comparte el kernel");
  }

  @Test
  void rejectsNullOrEmptyBytes() {
    assertThatThrownBy(() -> adapter.extractTextWithPages(null))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("vacío");
    assertThatThrownBy(() -> adapter.extractTextWithPages(new byte[0]))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("vacío");
  }

  @Test
  void aPasswordProtectedPdfIsRejectedAsEncrypted() throws Exception {
    byte[] pdf = encryptedPdf();

    assertThatThrownBy(() -> adapter.extractTextWithPages(pdf))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("contraseña");
  }

  @Test
  void aFileThatIsNotADocumentIsRejectedAsUnreadable() {
    byte[] invalid = new byte[] {0x00, 0x01, 0x02, 0x03, 0x04};

    assertThatThrownBy(() -> adapter.extractTextWithPages(invalid))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("dañado");
  }

  @Test
  void aTruncatedPdfIsRejectedAsUnreadable() throws Exception {
    byte[] valido = pdfWithText("contenido");
    byte[] truncado = java.util.Arrays.copyOf(valido, valido.length / 2);

    assertThatThrownBy(() -> adapter.extractTextWithPages(truncado))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("dañado");
  }

  private byte[] pdfWithText(String text) throws IOException {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(PDType1Font.HELVETICA, 12);
        stream.newLineAtOffset(50, 700);
        stream.showText(text);
        stream.endText();
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }

  private byte[] encryptedPdf() throws IOException {
    try (PDDocument document = new PDDocument()) {
      document.addPage(new PDPage());
      AccessPermission permission = new AccessPermission();
      StandardProtectionPolicy policy =
          new StandardProtectionPolicy("owner-secret", "user-secret", permission);
      document.protect(policy);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }
}
