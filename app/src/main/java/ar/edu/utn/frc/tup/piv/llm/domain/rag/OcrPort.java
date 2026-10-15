package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.Duration;
import java.util.Optional;

/** Reconocimiento óptico de caracteres de una página escaneada (HU #3989,
 * tarea 3991) y de una imagen publicada como material (contrato v1.3.0).
 * Aísla la librería concreta (Tess4J) detrás de un puerto. */
public interface OcrPort {
  /** @param pdfBytes contenido crudo del PDF
   * @param pageNumber página a reconocer, 1-based
   * @param budget presupuesto máximo de la página, o {@code null} sin tope
   * @return el texto reconocido, o vacío si el OCR está apagado, no disponible o
   *     se excede el presupuesto (HU #3989, B2) */
  Optional<String> recognize(byte[] pdfBytes, int pageNumber, Duration budget);

  /** @param pdfBytes contenido crudo del PDF
   * @param pageNumber página a reconocer, 1-based
   * @return el texto reconocido, o vacío si el OCR está apagado o no disponible */
  default Optional<String> recognize(byte[] pdfBytes, int pageNumber) {
    return recognize(pdfBytes, pageNumber, null);
  }

  /** Reconoce el texto de una imagen suelta (PNG, JPEG o WEBP) publicada como
   * material (contrato v1.3.0).
   * @param imageBytes contenido crudo de la imagen
   * @param budget presupuesto máximo, o {@code null} sin tope
   * @return el texto reconocido, o vacío si el OCR está apagado, no disponible,
   *     la imagen no se puede leer, no tiene texto o se excede el presupuesto */
  Optional<String> recognizeImage(byte[] imageBytes, Duration budget);

  /** @param imageBytes contenido crudo de la imagen
   * @return el texto reconocido, o vacío como en {@link #recognizeImage(byte[], Duration)} */
  default Optional<String> recognizeImage(byte[] imageBytes) {
    return recognizeImage(imageBytes, null);
  }
}
