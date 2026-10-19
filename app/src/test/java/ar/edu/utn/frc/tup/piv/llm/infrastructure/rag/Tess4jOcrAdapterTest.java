package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrTimeoutException;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
    assertThat(new Tess4jOcrAdapter(false, "spa", "", 25_000_000L).recognize(minimalPdf(), 1))
        .isEmpty();
  }

  @Test
  void invalidInputsReturnEmpty() {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);
    assertThat(adapter.recognize(null, 1)).isEmpty();
    assertThat(adapter.recognize(new byte[0], 1)).isEmpty();
    assertThat(adapter.recognize(new byte[] {1, 2, 3}, 0)).isEmpty();
  }

  @Test
  void anOutOfRangePageReturnsEmpty() throws Exception {
    assertThat(new Tess4jOcrAdapter(true, "spa", "", 25_000_000L).recognize(minimalPdf(), 5))
        .isEmpty();
  }

  @Test
  void aMissingNativeLibraryDegradesWithoutThrowing() throws Exception {
    // Sin tesseract-ocr instalado, el adaptador debe degradar a vacío, no romper.
    assertThat(new Tess4jOcrAdapter(true, "spa", "", 25_000_000L).recognize(minimalPdf(), 1))
        .isEmpty();
  }

  @Test
  void aBudgetedPageRunsOnTheBoundedPoolAndDegradesWithoutTheNativeLibrary() throws Exception {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);

    assertThat(adapter.recognize(minimalPdf(), 1, Duration.ofSeconds(30))).isEmpty();
    assertThat(adapter.recognize(minimalPdf(), 5, Duration.ofSeconds(30))).isEmpty();
  }

  @Test
  void aPageThatCannotFinishInsideTheBudgetIsSkipped() throws Exception {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);
    byte[] pdf = minimalPdf();

    // 1 ns: el timeout vence antes de que el hilo termine; no debe lanzar ni colgar.
    assertThat(adapter.recognize(pdf, 1, Duration.ofNanos(1))).isEmpty();
  }

  @Test
  void aNonPositiveBudgetRunsWithoutTheExecutor() throws Exception {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);

    assertThat(adapter.recognize(minimalPdf(), 1, Duration.ZERO)).isEmpty();
  }

  @Test
  void aNormalPageKeepsTheMaximumRenderDpi() {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);
    assertThat(adapter.effectiveDpi(new PDPage(new PDRectangle(595, 842)))).isEqualTo(300);
  }

  @Test
  void aLargePageLowersTheRenderDpiToStayWithinThePixelCap() {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);
    // A0 a 300 DPI supera el tope; el DPI debe bajar para acotar la memoria.
    int dpi = adapter.effectiveDpi(new PDPage(new PDRectangle(2384, 3370)));
    assertThat(dpi).isLessThan(300);
    assertThat(dpi).isGreaterThanOrEqualTo(72);
  }

  @Test
  void aRotatedLargePageAccountsForTheSwappedDimensions() {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);
    PDPage page = new PDPage(new PDRectangle(2384, 3370));
    page.setRotation(90);
    assertThat(adapter.effectiveDpi(page)).isLessThan(300);
  }

  /** WEBP sin pérdida de 1x1 píxel: lo lee solo el lector de TwelveMonkeys. */
  private static final String WEBP_1X1_BASE64 = "UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==";

  private static byte[] image(String format, int width, int height) throws IOException {
    BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(image, format, out);
    return out.toByteArray();
  }

  @Test
  void imageOcrIsSkippedWhenDisabledOrWithoutBytes() throws Exception {
    assertThat(new Tess4jOcrAdapter(false, "spa", "", 25_000_000L).recognizeImage(image("png", 4, 4)))
        .isEmpty();
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);
    assertThat(adapter.recognizeImage(null)).isEmpty();
    assertThat(adapter.recognizeImage(new byte[0])).isEmpty();
  }

  @Test
  void bytesThatNoReaderUnderstandsDegradeToEmpty() {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);

    assertThat(adapter.recognizeImage(new byte[] {1, 2, 3, 4})).isEmpty();
  }

  @Test
  void pngAndJpegImagesDegradeWithoutTheNativeLibrary() throws Exception {
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 25_000_000L);

    assertThat(adapter.recognizeImage(image("png", 8, 8))).isEmpty();
    assertThat(adapter.recognizeImage(image("jpg", 8, 8), Duration.ofSeconds(30))).isEmpty();
  }

  @Test
  void anImageOverItsBudgetFailsAsATransientTimeout() throws Exception {
    // Decodificar 30.000 x 30.000 px tarda ~1 s: con 1 ms de presupuesto vence seguro.
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 1_000_000L);
    byte[] slow = blankPng(30_000, 30_000);

    assertThatThrownBy(() -> adapter.recognizeImage(slow, Duration.ofMillis(1)))
        .isInstanceOf(OcrTimeoutException.class);
  }

  @Test
  void theAdapterReportsWhetherOcrIsEnabled() {
    assertThat(new Tess4jOcrAdapter(true, "spa", "", 25_000_000L).isEnabled()).isTrue();
    assertThat(new Tess4jOcrAdapter(false, "spa", "", 25_000_000L).isEnabled()).isFalse();
  }

  @Test
  void aMissingDataPathMeansTheOcrIsUnavailable() {
    Tess4jOcrAdapter wrongPath =
        new Tess4jOcrAdapter(true, "spa", "/no/existe/tessdata", 25_000_000L);

    assertThat(wrongPath.available()).isFalse();
    assertThat(wrongPath.unavailableReason()).isEqualTo("data_path_missing");
  }

  @Test
  void aDataPathWithEveryConfiguredLanguageIsAvailable(@TempDir Path tessdata) throws IOException {
    Files.createFile(tessdata.resolve("spa.traineddata"));
    Files.createFile(tessdata.resolve("eng.traineddata"));

    Tess4jOcrAdapter adapter =
        new Tess4jOcrAdapter(true, "spa+eng", tessdata.toString(), 25_000_000L);

    assertThat(adapter.available()).isTrue();
    assertThat(adapter.unavailableReason()).isNull();
  }

  @Test
  void aMissingLanguageFileMakesTheOcrUnavailable(@TempDir Path tessdata) throws IOException {
    Files.createFile(tessdata.resolve("spa.traineddata"));

    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa+eng", tessdata.toString(), 25_000_000L);

    assertThat(adapter.available()).isFalse();
    assertThat(adapter.unavailableReason()).isEqualTo("language_missing");
  }

  @Test
  void anUnavailableOcrDoesNotInvokeTheNative() throws Exception {
    // Sin tessdata válido no debe tocarse Tesseract: el nativo haría SIGSEGV.
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "/no/existe/tessdata", 25_000_000L);

    assertThat(adapter.recognizeImage(image("png", 8, 8))).isEmpty();
  }

  @Test
  void aBlankLanguageIsReportedAsAMissingLanguage(@TempDir Path tessdata) throws IOException {
    Files.createFile(tessdata.resolve("spa.traineddata"));

    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "", tessdata.toString(), 25_000_000L);

    assertThat(adapter.available()).isFalse();
    assertThat(adapter.unavailableReason()).isEqualTo("language_missing");
  }

  @Test
  void theWebpReaderIsRegisteredForImageIo() throws Exception {
    byte[] webp = Base64.getDecoder().decode(WEBP_1X1_BASE64);

    BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(webp));

    assertThat(decoded).isNotNull();
    assertThat(decoded.getWidth()).isEqualTo(1);
    assertThat(new Tess4jOcrAdapter(true, "spa", "", 25_000_000L).recognizeImage(webp)).isEmpty();
  }

  @Test
  void aLargeImageIsScaledDownToThePixelCap() {
    BoundedImageReader adapter = new BoundedImageReader(10_000L);
    BufferedImage large = new BufferedImage(400, 100, BufferedImage.TYPE_INT_RGB);
    BufferedImage small = new BufferedImage(50, 50, BufferedImage.TYPE_INT_RGB);

    BufferedImage bounded = adapter.boundedImage(large);

    assertThat((long) bounded.getWidth() * bounded.getHeight()).isLessThanOrEqualTo(10_000L);
    assertThat(bounded.getWidth()).isEqualTo(200);
    assertThat(adapter.boundedImage(small)).isSameAs(small);
  }

  @Test
  void aHugeCompressedImageIsSubsampledWhileDecoding() throws Exception {
    // 30.000 x 30.000 px en pocos KB: decodificada entera ocuparía ~3,6 GB.
    byte[] huge = blankPng(30_000, 30_000);
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 1_000_000L);

    BufferedImage decoded = new BoundedImageReader(1_000_000L).read(huge);

    assertThat(huge.length).isLessThan(1_000_000);
    assertThat(decoded.getWidth()).isEqualTo(1_000);
    assertThat((long) decoded.getWidth() * decoded.getHeight()).isLessThanOrEqualTo(1_000_000L);
    assertThat(adapter.recognizeImage(huge)).isEmpty();
  }

  @Test
  void theSubsamplingStepKeepsTheImageUnderThePixelCap() {
    BoundedImageReader adapter = new BoundedImageReader(10_000L);

    assertThat(adapter.subsamplingStep(10_000L)).isEqualTo(1);
    assertThat(adapter.subsamplingStep(40_000L)).isEqualTo(2);
    assertThat(adapter.subsamplingStep(50_000L)).isEqualTo(3);
  }

  @Test
  void bytesWithoutAnImageReaderDecodeToNull() throws Exception {
    assertThat(new BoundedImageReader(10_000L).read(new byte[] {1, 2, 3}))
        .isNull();
  }

  /** PNG en escala de grises de 1 bit, todo en cero, armado a mano para no
   * tener la imagen entera en memoria al generarlo. */
  private static byte[] blankPng(int width, int height) throws IOException {
    ByteArrayOutputStream compressed = new ByteArrayOutputStream();
    try (DeflaterOutputStream deflater = new DeflaterOutputStream(compressed)) {
      byte[] row = new byte[1 + (width + 7) / 8];
      for (int y = 0; y < height; y++) {
        deflater.write(row);
      }
    }
    ByteArrayOutputStream png = new ByteArrayOutputStream();
    png.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
    ByteArrayOutputStream header = new ByteArrayOutputStream();
    DataOutputStream fields = new DataOutputStream(header);
    fields.writeInt(width);
    fields.writeInt(height);
    fields.write(new byte[] {1, 0, 0, 0, 0});
    chunk(png, "IHDR", header.toByteArray());
    chunk(png, "IDAT", compressed.toByteArray());
    chunk(png, "IEND", new byte[0]);
    return png.toByteArray();
  }

  private static void chunk(ByteArrayOutputStream png, String type, byte[] data)
      throws IOException {
    DataOutputStream out = new DataOutputStream(png);
    byte[] name = type.getBytes(StandardCharsets.US_ASCII);
    CRC32 crc = new CRC32();
    crc.update(name);
    crc.update(data);
    out.writeInt(data.length);
    out.write(name);
    out.write(data);
    out.writeInt((int) crc.getValue());
  }
}
