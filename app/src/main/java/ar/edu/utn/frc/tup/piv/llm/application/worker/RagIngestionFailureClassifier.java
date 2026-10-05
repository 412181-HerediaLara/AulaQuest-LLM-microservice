package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import org.springframework.dao.DataAccessException;

/** Clasifica los fallos de ingesta en códigos estables para {@code last_error} y
 * para el campo {@code details} del evento de plataforma. Extraído de {@link
 * RagIngestionJobWorker} para acotar su tamaño (regla GodClass de PMD). */
final class RagIngestionFailureClassifier {

  /** Primer status HTTP de la familia 4xx (RFC 9110). */
  private static final int HTTP_CLIENT_ERROR_MIN = 400;

  /** Primer status HTTP fuera de la familia 4xx. */
  private static final int HTTP_CLIENT_ERROR_MAX = 500;

  private RagIngestionFailureClassifier() { }

  /** Código estable para {@code last_error}, sin mensajes de excepción, SQL ni
   * URLs: lo que se expone por {@code GET /rag/jobs} no debe filtrar detalles
   * internos.
   * @param failure fallo capturado
   * @return código estable del tipo de fallo */
  static String lastErrorCode(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof IngestionQualityBelowThresholdException) {
        return RagIngestionJobWorker.QUALITY_BELOW_THRESHOLD;
      }
      if (cause instanceof DataAccessException) {
        return "DATABASE_ERROR";
      }
    }
    return stableDetails(failure);
  }

  /** @param failure fallo capturado
   * @return {@code true} si es un rechazo por calidad, recuperable (#3989/3996) */
  static boolean isQualityFailure(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof IngestionQualityBelowThresholdException) {
        return true;
      }
    }
    return false;
  }

  /** @param failure fallo capturado
   * @return {@code true} si el mensaje del fallo expone una URL interna o externa */
  static boolean hasSensitiveUrl(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof HtmlExtractionException || cause instanceof CourseContentException) {
        return true;
      }
    }
    return false;
  }

  /** @param failure fallo que ya se decidió permanente
   * @return código estable para el campo {@code details} del evento. No incluye
   *     el mensaje de la excepción ni la URL: viaja a un topic consumido por
   *     Tema 02; el detalle crudo queda solo en {@code last_error}. */
  static String stableDetails(RuntimeException failure) {
    Throwable cause = failure;
    while (cause != null) {
      String code = codeFor(cause);
      if (code != null) {
        return code;
      }
      cause = cause.getCause();
    }
    return RagIngestionJobWorker.PROCESSING_ERROR;
  }

  private static String codeFor(Throwable failure) {
    return switch (failure) {
      case InvalidDocumentSourceException invalid -> RagIngestionJobWorker.INVALID_SOURCE;
      case TranscriptNotFoundException missing -> RagIngestionJobWorker.TRANSCRIPT_UNAVAILABLE;
      case HtmlExtractionException html ->
          isClientError(html.httpStatus())
              ? RagIngestionJobWorker.SOURCE_REJECTED
              : RagIngestionJobWorker.SOURCE_UNREACHABLE;
      case CourseContentException content ->
          isClientError(content.httpStatus())
              ? RagIngestionJobWorker.GATEWAY_REJECTED
              : RagIngestionJobWorker.GATEWAY_UNREACHABLE;
      default -> null;
    };
  }

  private static boolean isClientError(int httpStatus) {
    return httpStatus >= HTTP_CLIENT_ERROR_MIN && httpStatus < HTTP_CLIENT_ERROR_MAX;
  }
}
