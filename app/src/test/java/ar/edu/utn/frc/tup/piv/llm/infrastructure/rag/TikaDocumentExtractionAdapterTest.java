package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.junit.jupiter.api.Test;

class TikaDocumentExtractionAdapterTest {
  private final TikaDocumentExtractionAdapter adapter = new TikaDocumentExtractionAdapter();

  private byte[] minimalDocx(String text) throws IOException {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
      zos.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>").getBytes());
      zos.closeEntry();
      zos.putNextEntry(new ZipEntry("word/document.xml"));
      zos.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body><w:p><w:r><w:t>" + text + "</w:t></w:r></w:p></w:body></w:document>").getBytes());
      zos.closeEntry();
      zos.putNextEntry(new ZipEntry("_rels/.rels"));
      zos.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>").getBytes());
      zos.closeEntry();
    }
    return baos.toByteArray();
  }

  @Test
  void extractsDocxAsSinglePage() throws Exception {
    byte[] docx = minimalDocx("Contenido de prueba DOCX");
    var extracted = adapter.extractTextWithPages(docx);
    assertThat(extracted.totalPages()).isEqualTo(1);
    assertThat(extracted.pages()).hasSize(1);
    assertThat(extracted.fullText()).contains("Contenido de prueba DOCX");
  }

  @Test
  void extractsTheTextOfEachPageWithItsPageNumber() throws Exception {
    byte[] pdf = pdfWithText("Docker comparte el kernel del sistema anfitrion.");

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
        .hasMessageContaining("vacio");
    assertThatThrownBy(() -> adapter.extractTextWithPages(new byte[0]))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("vacio");
  }

  @Test
  void aPasswordProtectedPdfIsRejectedAsEncrypted() throws Exception {
    byte[] pdf = encryptedPdf();

    assertThatThrownBy(() -> adapter.extractTextWithPages(pdf))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("contrasena");
  }

  @Test
  void aFileThatIsNotADocumentIsRejectedAsUnreadable() {
    byte[] invalid = new byte[] {0x00, 0x01, 0x02, 0x03, 0x04};

    assertThatThrownBy(() -> adapter.extractTextWithPages(invalid))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("blanca");
  }

  @Test
  void aTruncatedPdfIsRejectedAsUnreadable() throws Exception {
    byte[] valido = pdfWithText("contenido");
    byte[] truncado = java.util.Arrays.copyOf(valido, valido.length / 2);

    assertThatThrownBy(() -> adapter.extractTextWithPages(truncado))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("blanca");
  }

  private byte[] pdfWithText(String text) throws IOException {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 12);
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
