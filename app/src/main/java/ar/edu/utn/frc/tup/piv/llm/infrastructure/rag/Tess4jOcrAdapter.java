package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrTimeoutException;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.Optional;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.TesseractException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** OCR de páginas escaneadas (HU #3989, tarea 3991) y de imágenes publicadas
 * como material (contrato v1.3.0) con Tess4J. Requiere el
 * binario Tesseract en el contenedor; si falta o el OCR está apagado, degrada a
 * "página sin texto" sin abortar la ingesta. */
@Component
public final class Tess4jOcrAdapter implements OcrPort {

  /** Diagnóstico de OCR no disponible. */
  private static final Logger LOG = LoggerFactory.getLogger(Tess4jOcrAdapter.class);
  /** Resolución de renderizado de la página a OCR. */
  private static final int RENDER_DPI = 300;
  /** DPI mínimo al que se degrada una página demasiado grande, para acotar la
   * memoria del render sin volverlo inútil. */
  private static final int MIN_RENDER_DPI = 72;
  /** Puntos por pulgada de la unidad de página PDF (1 pt = 1/72 in). */
  private static final double POINTS_PER_INCH = 72.0;
  /** Rotación de página de un cuarto de vuelta: intercambia ancho y alto. */
  private static final int ROTATION_QUARTER_TURN = 90;
  /** Rotación de página de tres cuartos de vuelta: también intercambia ancho y alto. */
  private static final int ROTATION_THREE_QUARTER_TURN = 270;

  /** Interruptor del OCR. */
  private final boolean enabled;
  /** Idiomas de Tesseract (p.ej. "spa" o "spa+eng"). */
  private final String language;
  /** Ruta a tessdata resuelta al construir (configurada, {@code TESSDATA_PREFIX}
   * o una estándar), o {@code null} si no hay ninguna. */
  private final String dataPath;
  /** Motivo de indisponibilidad, calculado una vez al construir: tessdata no
   * cambia en runtime y así no se revisa el filesystem en cada OCR. */
  private final String availabilityIssue;
  /** Píxeles máximos de una página renderizada; en páginas grandes se baja el
   * DPI en vez de dibujarlas a resolución completa. */
  private final long maxPixels;
  /** Decodifica las imágenes del material sin pasar de {@link #maxPixels}. */
  private final BoundedImageReader images;

  /** @param enabledParam interruptor del OCR
   * @param languageParam idiomas de Tesseract
   * @param dataPathParam ruta a tessdata, o vacío
   * @param maxPixelsParam píxeles máximos por página renderizada */
  public Tess4jOcrAdapter(
      @Value("${llm.rag.ocr.enabled:false}") boolean enabledParam,
      @Value("${llm.rag.ocr.language:spa+eng}") String languageParam,
      @Value("${llm.rag.ocr.data-path:}") String dataPathParam,
      @Value("${llm.rag.ocr.max-pixels:25000000}") long maxPixelsParam) {
    this.enabled = enabledParam;
    this.language = languageParam;
    this.dataPath = TessdataAvailability.resolve(dataPathParam);
    this.availabilityIssue = TessdataAvailability.reason(this.dataPath, languageParam);
    this.maxPixels = maxPixelsParam;
    this.images = new BoundedImageReader(maxPixelsParam);
  }

  @Override
  public Optional<String> recognize(byte[] pdfBytes, int pageNumber, Duration budget) {
    if (!enabled || pdfBytes == null || pdfBytes.length == 0 || pageNumber < 1) {
      return Optional.empty();
    }
    return OcrBudget.run(
        () -> recognizeNow(pdfBytes, pageNumber),
        budget,
        "la página " + pageNumber,
        Optional::empty);
  }

  @Override
  public Optional<String> recognizeImage(byte[] imageBytes, Duration budget) {
    if (!enabled || imageBytes == null || imageBytes.length == 0) {
      return Optional.empty();
    }
    return OcrBudget.run(
        () -> recognizeImageNow(imageBytes),
        budget,
        "la imagen",
        () -> {
          throw new OcrTimeoutException("El OCR de la imagen excedió su presupuesto");
        });
  }

  @Override
  public boolean isEnabled() {
    return enabled;
  }

  @Override
  public boolean available() {
    return availabilityIssue == null;
  }

  @Override
  public String unavailableReason() {
    return availabilityIssue;
  }

  private Optional<String> recognizeImageNow(byte[] imageBytes) {
    try {
      BufferedImage image = images.read(imageBytes);
      if (image == null) {
        LOG.warn("OCR: no hay lector para la imagen o está dañada; se omite");
        return Optional.empty();
      }
      return ocr(image);
    } catch (Exception | LinkageError notAvailable) {
      LOG.warn("OCR no disponible para la imagen: {}", notAvailable.getMessage());
      return Optional.empty();
    } catch (Error nativeFailure) {
      OcrBudget.rethrowIfFatal(nativeFailure);
      LOG.warn("OCR falló por error nativo en la imagen: {}", nativeFailure.getMessage());
      return Optional.empty();
    }
  }

  /** @param image imagen a reconocer
   * @return el texto reconocido, o vacío si no hay texto
   * @throws TesseractException si Tesseract falla */
  private Optional<String> ocr(BufferedImage image) throws TesseractException {
    if (!available()) {
      // Sin tessdata válido, Tesseract hace SIGSEGV en recog_all_words y mata
      // la
      // JVM (no es una excepción atrapable). Se degrada a "sin texto" sin
      // invocar el nativo (RNF1).
      return Optional.empty();
    }
    Tesseract tesseract = new Tesseract();
    if (dataPath != null && !dataPath.isBlank()) {
      tesseract.setDatapath(dataPath);
    }
    tesseract.setLanguage(language);
    String text = tesseract.doOCR(image);
    return text == null || text.isBlank() ? Optional.empty() : Optional.of(text);
  }

  private Optional<String> recognizeNow(byte[] pdfBytes, int pageNumber) {
    try (PDDocument document = Loader.loadPDF(pdfBytes)) {
      if (pageNumber > document.getNumberOfPages()) {
        return Optional.empty();
      }
      BufferedImage image = new PDFRenderer(document).renderImageWithDPI(
          pageNumber - 1, effectiveDpi(document.getPage(pageNumber - 1)));
      return ocr(image);
    } catch (Exception | LinkageError notAvailable) {
      // LinkageError cubre la ausencia del binario nativo de Tesseract: el OCR
      // es opcional y la ingesta debe continuar sin él.
      LOG.warn("OCR no disponible en la página {}: {}", pageNumber, notAvailable.getMessage());
      return Optional.empty();
    } catch (Error nativeFailure) {
      // JNA lanza java.lang.Error ("Invalid memory access") cuando tessdata o
      // la
      // librería están a medias; los errores que comprometen la JVM se
      // propagan.
      OcrBudget.rethrowIfFatal(nativeFailure);
      LOG.warn(
          "OCR falló por error nativo en la página {}: {}",
          pageNumber,
          nativeFailure.getMessage());
      return Optional.empty();
    }
  }

  /** Calcula el DPI que mantiene el render por debajo de {@link #maxPixels},
   * considerando la rotación de la página.
   * @param page página a renderizar
   * @return DPI acotado a [MIN_RENDER_DPI, RENDER_DPI] */
  int effectiveDpi(PDPage page) {
    PDRectangle box = page.getMediaBox();
    double widthPoints = Math.abs(box.getWidth());
    double heightPoints = Math.abs(box.getHeight());
    int rotation = page.getRotation();
    if (rotation == ROTATION_QUARTER_TURN || rotation == ROTATION_THREE_QUARTER_TURN) {
      double swap = widthPoints;
      widthPoints = heightPoints;
      heightPoints = swap;
    }
    if (widthPoints <= 0 || heightPoints <= 0) {
      return RENDER_DPI;
    }
    // píxeles = (anchoPt * dpi / 72) * (altoPt * dpi / 72)
    double dpiForCap = POINTS_PER_INCH * Math.sqrt(maxPixels / (widthPoints * heightPoints));
    int dpi = (int) Math.floor(Math.min(RENDER_DPI, dpiForCap));
    return Math.max(dpi, MIN_RENDER_DPI);
  }
}
