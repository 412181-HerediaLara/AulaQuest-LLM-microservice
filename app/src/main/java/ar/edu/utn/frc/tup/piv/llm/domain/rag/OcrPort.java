package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.Duration;
import java.util.Optional;

/** Reconocimiento óptico de caracteres de una página escaneada (HU #3989,
 * tarea 3991) y de una imagen publicada como material (contrato v1.3.0).
 * Aísla la librería concreta (Tess4J) detrás de un puerto. */
public interface OcrPort {

  /** Motivo de indisponibilidad: falta el data-path de tessdata o el directorio. */
  String UNAVAILABLE_DATA_PATH_MISSING = "data_path_missing";

  /** Motivo de indisponibilidad: falta el {@code <lang>.traineddata} de un idioma. */
  String UNAVAILABLE_LANGUAGE_MISSING = "language_missing";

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

  /** @param imageBytes imagen suelta del material (PNG, JPEG o WEBP)
   * @param budget presupuesto máximo, o {@code null} sin tope
   * @return el texto reconocido, o vacío si el OCR está apagado, no disponible,
   *     la imagen no se puede leer o no tiene texto
   * @throws OcrTimeoutException si se excede el presupuesto */
  Optional<String> recognizeImage(byte[] imageBytes, Duration budget);

  /** @param imageBytes contenido crudo de la imagen
   * @return el texto reconocido, o vacío si no hay texto o el OCR no está */
  default Optional<String> recognizeImage(byte[] imageBytes) {
    return recognizeImage(imageBytes, null);
  }

  /** @return {@code false} si el OCR está apagado en este entorno */
  default boolean isEnabled() {
    return true;
  }

  /** Indica si el motor puede ejecutarse sin arriesgar un fallo nativo: con
   * Tesseract, que el data-path de tessdata exista y cada idioma configurado
   * tenga su traineddata. Una implementación no puede asumir que
   * {@code isEnabled()} alcance: por defecto se delega en él.
   * @return {@code true} si el OCR está listo para invocar el nativo */
  default boolean available() {
    return isEnabled();
  }

  /** @return el motivo cerrado de indisponibilidad ({@code data_path_missing} o
   *     {@code language_missing}), o {@code null} si el OCR está disponible */
  default String unavailableReason() {
    return null;
  }
}
