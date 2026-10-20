package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** Extrae el texto de una imagen publicada como material (PNG, JPEG o WEBP,
 * contrato v1.3.0) por OCR. Una imagen sin texto reconocible no se indexa: es
 * un fallo de calidad, que termina en {@code QUALITY_CHECK_FAILED}. */
final class ImageTextExtractor {

  /** Regla de calidad que incumple una imagen sin texto. */
  static final String IMAGE_WITHOUT_TEXT = "IMAGE_WITHOUT_TEXT";

  /** Regla de calidad de una imagen cuyo OCR venció en todos sus intentos. */
  static final String IMAGE_OCR_TIMEOUT = "IMAGE_OCR_TIMEOUT";

  /** Intentos con timeout que se toleran: Tesseract sigue corriendo tras un
   * timeout, así que más reintentos solo ocupan los hilos del OCR. */
  static final int MAX_TIMED_OUT_ATTEMPTS = 2;

  /** Código del contrato con el que se rechaza una imagen sin OCR disponible. */
  static final String UNSUPPORTED_MEDIA_TYPE = "UNSUPPORTED_MEDIA_TYPE";

  /** OCR de la imagen. */
  private final OcrPort ocr;

  /** Presupuesto máximo del OCR de una imagen. */
  private final Duration budget;

  /** @param ocrParam OCR de la imagen
   * @param budgetParam presupuesto máximo del OCR, o {@code null} sin tope */
  ImageTextExtractor(OcrPort ocrParam, Duration budgetParam) {
    this.ocr = ocrParam;
    this.budget = budgetParam;
  }

  /** Sin OCR (apagado o sin tessdata válido) una imagen no se puede indexar en
   * este entorno: se rechaza antes de descargarla, en vez de invocar el nativo
   * o reportarla como imagen sin texto.
   * @throws MaterialRejectionException con {@code UNSUPPORTED_MEDIA_TYPE} */
  void ensureAvailable() {
    if (!ocr.isEnabled() || !ocr.available()) {
      throw new MaterialRejectionException(
          UNSUPPORTED_MEDIA_TYPE, "El OCR de imágenes no está disponible en este entorno");
    }
  }

  /** @param job trabajo FILE de la imagen
   * @param bytes contenido de la imagen, ya validado
   * @return una página con el texto reconocido
   * @throws IngestionQualityBelowThresholdException si no tiene texto o si el OCR
   *     vence en el último intento tolerado (antes, el timeout se reintenta) */
  List<ExtractedPage> extract(RagIngestionJob job, byte[] bytes) {
    Optional<String> text = recognize(job, bytes).map(String::strip);
    if (text.isEmpty() || text.get().isEmpty()) {
      throw new IngestionQualityBelowThresholdException(
          withoutText(job), List.of(IMAGE_WITHOUT_TEXT));
    }
    return List.of(new ExtractedPage(1, text.get()));
  }

  private Optional<String> recognize(RagIngestionJob job, byte[] bytes) {
    try {
      return ocr.recognizeImage(bytes, budget);
    } catch (OcrTimeoutException timeout) {
      if (job.attempts() + 1 >= MAX_TIMED_OUT_ATTEMPTS) {
        IngestionQualityBelowThresholdException exhausted =
            new IngestionQualityBelowThresholdException(
                withoutText(job), List.of(IMAGE_OCR_TIMEOUT));
        exhausted.initCause(timeout);
        throw exhausted;
      }
      throw timeout;
    }
  }

  private static QualityReport withoutText(RagIngestionJob job) {
    return new QualityReport(
        null, job.courseCohortId(), job.contentId(), job.version(), 1, 0.0, 0.0, 1, 0, false,
        null);
  }
}
