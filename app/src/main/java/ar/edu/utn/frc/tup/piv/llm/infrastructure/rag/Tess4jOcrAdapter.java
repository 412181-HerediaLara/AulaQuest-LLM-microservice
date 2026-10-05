package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import java.awt.image.BufferedImage;
import java.util.Optional;
import net.sourceforge.tess4j.Tesseract;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** OCR de páginas escaneadas con Tess4J (HU #3989, tarea 3991). Requiere el
 * binario Tesseract en el contenedor; si falta o el OCR está apagado, degrada a
 * "página sin texto" sin abortar la ingesta. */
@Component
public final class Tess4jOcrAdapter implements OcrPort {

  /** Diagnóstico de OCR no disponible. */
  private static final Logger LOG = LoggerFactory.getLogger(Tess4jOcrAdapter.class);
  /** Resolución de renderizado de la página a OCR. */
  private static final int RENDER_DPI = 300;

  /** Interruptor del OCR. */
  private final boolean enabled;
  /** Idiomas de Tesseract (p.ej. "spa" o "spa+eng"). */
  private final String language;
  /** Ruta a tessdata, o vacío para la del sistema. */
  private final String dataPath;

  /** @param enabledParam interruptor del OCR
   * @param languageParam idiomas de Tesseract
   * @param dataPathParam ruta a tessdata, o vacío */
  public Tess4jOcrAdapter(
      @Value("${llm.rag.ocr.enabled:false}") boolean enabledParam,
      @Value("${llm.rag.ocr.language:spa+eng}") String languageParam,
      @Value("${llm.rag.ocr.data-path:}") String dataPathParam) {
    this.enabled = enabledParam;
    this.language = languageParam;
    this.dataPath = dataPathParam;
  }

  @Override
  public Optional<String> recognize(byte[] pdfBytes, int pageNumber) {
    if (!enabled || pdfBytes == null || pdfBytes.length == 0 || pageNumber < 1) {
      return Optional.empty();
    }
    try (PDDocument document = Loader.loadPDF(pdfBytes)) {
      if (pageNumber > document.getNumberOfPages()) {
        return Optional.empty();
      }
      BufferedImage image =
          new PDFRenderer(document).renderImageWithDPI(pageNumber - 1, RENDER_DPI);
      Tesseract tesseract = new Tesseract();
      if (dataPath != null && !dataPath.isBlank()) {
        tesseract.setDatapath(dataPath);
      }
      tesseract.setLanguage(language);
      String text = tesseract.doOCR(image);
      return text == null || text.isBlank() ? Optional.empty() : Optional.of(text);
    } catch (Exception | LinkageError notAvailable) {
      // LinkageError cubre la ausencia del binario nativo de Tesseract: el OCR
      // es opcional y la ingesta debe continuar sin él.
      LOG.warn("OCR no disponible en la página {}: {}", pageNumber, notAvailable.getMessage());
      return Optional.empty();
    }
  }
}
