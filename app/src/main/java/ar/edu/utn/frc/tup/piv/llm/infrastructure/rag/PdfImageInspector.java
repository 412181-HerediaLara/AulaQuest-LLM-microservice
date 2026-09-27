package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Utilidades de bajo nivel sobre imágenes y páginas de un PDF: firma de
 * deduplicación, epígrafe cercano y codificación Base64. */
final class PdfImageInspector {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(PdfImageInspector.class);
  /** Cantidad de bytes de la imagen muestreados para calcular su firma de
   * deduplicación. */
  private static final int IMAGE_SIGNATURE_SAMPLE_BYTES = 64;
  /** Formato de imagen utilizado para codificar extracciones. */
  private static final String PNG_FORMAT = "png";
  /** Título de respaldo cuando el PDF no declara un epígrafe. */
  private static final String PAGE_FIGURE_PREFIX = "Figura Pág. ";
  /** Frases que sugieren un título. */
  private static final Pattern TITLE_HINT_PATTERN =
      Pattern.compile(
          "(?i)(Figura\\s*\\d+[:\\.]?[^\\n\\r]+|Imagen\\s*\\d+[:\\.]?[^\\n\\r]+"
              + "|Diagrama\\s*\\d+[:\\.]?[^\\n\\r]+|Gráfico\\s*\\d+[:\\.]?[^\\n\\r]+"
              + "|Esquema\\s*\\d+[:\\.]?[^\\n\\r]+)");

  private PdfImageInspector() { }

  /** @param img imagen a identificar
   * @return una firma de deduplicación basada en tamaño y una muestra de bytes */
  static String computeImageSignature(PDImageXObject img) {
    try {
      byte[] sample = new byte[IMAGE_SIGNATURE_SAMPLE_BYTES];
      try (var is = img.createInputStream()) {
        is.read(sample);
        return img.getWidth() + "x" + img.getHeight() + "_" + Arrays.hashCode(sample);
      }
    } catch (Exception exception) {
      return img.getWidth() + "x" + img.getHeight();
    }
  }

  /** @param document PDF a inspeccionar
   * @param pageNumber página donde buscar un epígrafe
   * @return el epígrafe encontrado, o {@code "Figura Pág. N"} si no hay ninguno */
  static String findTitleHintOnPage(PDDocument document, int pageNumber) {
    try {
      PDFTextStripper stripper = new PDFTextStripper();
      stripper.setSortByPosition(true);
      stripper.setStartPage(pageNumber);
      stripper.setEndPage(pageNumber);
      Matcher matcher = TITLE_HINT_PATTERN.matcher(stripper.getText(document));
      if (matcher.find()) {
        return matcher.group(1).trim();
      }
    } catch (Exception ignored) {
      // sin epígrafe detectable: se usa el fallback "Figura Pág. N"
    }
    return PAGE_FIGURE_PREFIX + pageNumber;
  }

  /** @param image imagen a codificar
   * @return la imagen como data URI Base64 en PNG, o cadena vacía si falla */
  static String convertToBase64(BufferedImage image) {
    try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
      ImageIO.write(image, PNG_FORMAT, baos);
      return "data:image/" + PNG_FORMAT + ";base64," + Base64.getEncoder().encodeToString(baos.toByteArray());
    } catch (Exception exception) {
      LOG.warn("Error convirtiendo imagen a Base64: {}", exception.getMessage());
      return "";
    }
  }
}
