package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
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
    assertThat(adapter.recognizeImage(image("png", 8, 8), Duration.ofNanos(1))).isEmpty();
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
    Tess4jOcrAdapter adapter = new Tess4jOcrAdapter(true, "spa", "", 10_000L);
    BufferedImage large = new BufferedImage(400, 100, BufferedImage.TYPE_INT_RGB);
    BufferedImage small = new BufferedImage(50, 50, BufferedImage.TYPE_INT_RGB);

    BufferedImage bounded = adapter.boundedImage(large);

    assertThat((long) bounded.getWidth() * bounded.getHeight()).isLessThanOrEqualTo(10_000L);
    assertThat(bounded.getWidth()).isEqualTo(200);
    assertThat(adapter.boundedImage(small)).isSameAs(small);
  }
}
