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
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.junit.jupiter.api.Test;

class TikaDocumentExtractionAdapterTest {
  private final TikaDocumentExtractionAdapter adapter = new TikaDocumentExtractionAdapter(2000);

  private byte[] minimalDocx(String text) throws IOException {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
      zos.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>").getBytes());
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
  void detectsTheRealOfficeTypeFromTheContent() throws Exception {
    assertThat(adapter.detectMediaType(minimalDocx("Hola")))
        .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    assertThat(adapter.detectMediaType(null)).isNull();
    assertThat(adapter.detectMediaType(new byte[0])).isNull();
  }

  @Test
  void extractsALegacyExcelWorkbookFromTheMaterialContract() throws Exception {
    // .xls (OLE2): Tika debe detectarlo como application/vnd.ms-excel, no como un
    // contenedor genérico, para que no quede afuera de la lista blanca.
    byte[] xls;
    try (var workbook = new org.apache.poi.hssf.usermodel.HSSFWorkbook();
        var out = new ByteArrayOutputStream()) {
      workbook.createSheet("Notas").createRow(0).createCell(0).setCellValue("Vectores en Excel 97");
      workbook.write(out);
      xls = out.toByteArray();
    }

    var extracted = adapter.extractTextWithPages(xls);

    assertThat(extracted.fullText()).contains("Vectores en Excel 97");
  }

  @Test
  void extractsALegacyPowerPointFromTheMaterialContract() throws Exception {
    byte[] ppt;
    try (var slides = new org.apache.poi.hslf.usermodel.HSLFSlideShow();
        var out = new ByteArrayOutputStream()) {
      slides.createSlide().addTitle().setText("Matrices en PowerPoint 97");
      slides.write(out);
      ppt = out.toByteArray();
    }

    var extracted = adapter.extractTextWithPages(ppt);

    assertThat(extracted.fullText()).contains("Matrices en PowerPoint 97");
  }

  @Test
  void extractsACsvFromTheMaterialContract() throws Exception {
    byte[] csv =
        "alumno,tema,nota\nAna,Vectores,9\nLuis,Matrices,7\n"
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);

    var extracted = adapter.extractTextWithPages(csv);

    assertThat(extracted.pages()).hasSize(1);
    assertThat(extracted.fullText()).contains("Vectores").contains("Matrices");
  }

  @Test
  void extractsPlainTextFromTheMaterialContract() throws Exception {
    byte[] txt =
        "Resumen de la clase: los microservicios se comunican por eventos."
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);

    var extracted = adapter.extractTextWithPages(txt);

    assertThat(extracted.pages()).hasSize(1);
    assertThat(extracted.fullText()).contains("microservicios se comunican por eventos");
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
        .hasMessageContaining("danado");
  }

  @Test
  void extractsEachPageOfAMultiPagePdfWithItsPageNumber() throws Exception {
    byte[] pdf = pdfWithText("Contenido de la primera pagina", "Contenido de la segunda pagina");

    var extracted = adapter.extractTextWithPages(pdf);

    assertThat(extracted.totalPages()).isEqualTo(2);
    assertThat(extracted.pages()).hasSize(2);
    assertThat(extracted.pages().get(0).pageNumber()).isEqualTo(1);
    assertThat(extracted.pages().get(0).text()).contains("primera pagina");
    assertThat(extracted.pages().get(1).pageNumber()).isEqualTo(2);
    assertThat(extracted.pages().get(1).text()).contains("segunda pagina");
  }

  @Test
  void aDocumentAboveThePageCapIsRejected() throws Exception {
    byte[] pdf = pdfWithText("Primera pagina", "Segunda pagina");
    TikaDocumentExtractionAdapter capped = new TikaDocumentExtractionAdapter(1);

    assertThatThrownBy(() -> capped.extractTextWithPages(pdf))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("máximo permitido de 1");
  }

  @Test
  void aDocumentAtThePageCapIsAccepted() throws Exception {
    byte[] pdf = pdfWithText("Primera pagina", "Segunda pagina");
    TikaDocumentExtractionAdapter capped = new TikaDocumentExtractionAdapter(2);

    assertThat(capped.extractTextWithPages(pdf).totalPages()).isEqualTo(2);
  }

  @Test
  void extractsTheTextOfAPptx() throws Exception {
    byte[] pptx = minimalPptx("Contenido de prueba PPTX");

    var extracted = adapter.extractTextWithPages(pptx);

    assertThat(extracted.pages()).hasSize(1);
    assertThat(extracted.pages().get(0).pageNumber()).isEqualTo(1);
    assertThat(extracted.fullText()).contains("Contenido de prueba PPTX");
  }

  @Test
  void aThreePagePdfYieldsExactlyThreeNumberedBlocks() throws Exception {
    byte[] pdf =
        pdfWithText("Primera pagina del documento", "Segunda pagina del documento", "Tercera pagina del documento");

    var extracted = adapter.extractTextWithPages(pdf);

    assertThat(extracted.totalPages()).isEqualTo(3);
    assertThat(extracted.pages()).hasSize(3);
    assertThat(extracted.pages()).extracting(p -> p.pageNumber()).containsExactly(1, 2, 3);
    assertThat(extracted.pages().get(2).text()).contains("Tercera pagina");
  }

  @Test
  void aThreeSlidePptxYieldsExactlyThreeNumberedBlocks() throws Exception {
    byte[] pptx =
        minimalPptx("Slide uno", "Slide dos", "Slide tres");

    var extracted = adapter.extractTextWithPages(pptx);

    assertThat(extracted.totalPages()).isEqualTo(3);
    assertThat(extracted.pages()).hasSize(3);
    assertThat(extracted.pages()).extracting(p -> p.pageNumber()).containsExactly(1, 2, 3);
    assertThat(extracted.pages().get(2).text()).contains("Slide tres");
  }

  @Test
  void aPlainZipThatIsNotAnOfficeDocumentIsRejectedByTheWhitelist() throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      zos.putNextEntry(new ZipEntry("notas.txt"));
      zos.write("solo un zip comun".getBytes());
      zos.closeEntry();
    }

    assertThatThrownBy(() -> adapter.extractTextWithPages(baos.toByteArray()))
        .isInstanceOf(InvalidDocumentSourceException.class)
        .hasMessageContaining("lista blanca");
  }

  private byte[] minimalPptx(String... texts) throws IOException {
    try (XMLSlideShow ppt = new XMLSlideShow()) {
      for (String text : texts) {
        ppt.createSlide().createTextBox().setText(text);
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      ppt.write(out);
      return out.toByteArray();
    }
  }

  @Test
  void aScannedPageWithoutTextButWithAnImageIsKeptForOcrRouting() throws Exception {
    byte[] pdf = pdfWithImageOnlyPage(600, 800);

    var extracted = adapter.extractTextWithPages(pdf);

    assertThat(extracted.totalPages()).isEqualTo(1);
    assertThat(extracted.pages()).hasSize(1);
    assertThat(extracted.pages().get(0).pageNumber()).isEqualTo(1);
    assertThat(extracted.pages().get(0).signals().imageAreaRatio()).isGreaterThan(0.0);
    assertThat(extracted.pages().get(0).text()).isBlank();
  }

  @Test
  void aBlankMiddlePageDoesNotShiftTheSignalsOfTheFollowingPages() throws Exception {
    byte[] pdf = pdfWithTextImageAndText();

    var extracted = adapter.extractTextWithPages(pdf);

    assertThat(extracted.totalPages()).isEqualTo(3);
    assertThat(extracted.pages()).extracting(p -> p.pageNumber()).containsExactly(1, 2, 3);
    // La página 2 (escaneada, sin capa de texto) conserva su propia señal de
    // imagen y la 3 no hereda la de la 2: Tika emite un div.page por página, de
    // modo que el índice de PDFBox coincide con el número de página (A1 PR #81).
    assertThat(extracted.pages().get(1).text()).isBlank();
    assertThat(extracted.pages().get(1).signals().imageAreaRatio()).isGreaterThan(0.0);
    assertThat(extracted.pages().get(2).text()).contains("Tercera pagina");
    assertThat(extracted.pages().get(2).signals().imageAreaRatio()).isZero();
  }

  private byte[] pdfWithTextImageAndText() throws IOException {
    try (PDDocument document = new PDDocument()) {
      addTextPage(document, "Primera pagina");
      addImageOnlyPage(document);
      addTextPage(document, "Tercera pagina");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }

  private void addTextPage(PDDocument document, String text) throws IOException {
    PDPage page = new PDPage();
    document.addPage(page);
    try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
      stream.beginText();
      stream.setFont(
          new org.apache.pdfbox.pdmodel.font.PDType1Font(
              org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA),
          12);
      stream.newLineAtOffset(50, 700);
      stream.showText(text);
      stream.endText();
    }
  }

  private void addImageOnlyPage(PDDocument document) throws IOException {
    PDPage page = new PDPage();
    document.addPage(page);
    java.awt.image.BufferedImage image =
        new java.awt.image.BufferedImage(600, 800, java.awt.image.BufferedImage.TYPE_INT_RGB);
    var graphics = image.createGraphics();
    graphics.setColor(java.awt.Color.LIGHT_GRAY);
    graphics.fillRect(0, 0, 600, 800);
    graphics.dispose();
    var xobject =
        org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document, image);
    try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
      stream.drawImage(xobject, 50, 50);
    }
  }

  private byte[] pdfWithImageOnlyPage(int width, int height) throws IOException {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      java.awt.image.BufferedImage image =
          new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB);
      var graphics = image.createGraphics();
      graphics.setColor(java.awt.Color.LIGHT_GRAY);
      graphics.fillRect(0, 0, width, height);
      graphics.dispose();
      var xobject =
          org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document, image);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.drawImage(xobject, 50, 50);
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      document.save(out);
      return out.toByteArray();
    }
  }

  private byte[] pdfWithText(String... texts) throws IOException {
    try (PDDocument document = new PDDocument()) {
      for (String text : texts) {
        PDPage page = new PDPage();
        document.addPage(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
          stream.beginText();
          stream.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 12);
          stream.newLineAtOffset(50, 700);
          stream.showText(text);
          stream.endText();
        }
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
