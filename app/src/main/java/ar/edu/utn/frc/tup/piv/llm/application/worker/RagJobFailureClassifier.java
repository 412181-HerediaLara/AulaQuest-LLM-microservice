package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagErrorClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import org.springframework.dao.DataAccessException;

/** Clasifica los fallos de un trabajo de ingesta: si conviene reintentar y qué
 * código estable se reporta. Se extrajo del worker para mantenerlo cohesivo. */
final class RagJobFailureClassifier {

  /** Primer status de la familia 4xx (fallo del cliente). */
  private static final int HTTP_CLIENT_ERROR_MIN = 400;
  /** Límite superior de la familia 4xx. */
  private static final int HTTP_CLIENT_ERROR_MAX = 500;

  /** Clasificador de fallos del dominio. */
  private final RagErrorClassifier classifier;

  /** Crea el clasificador. */
  RagJobFailureClassifier() {
    this.classifier = new RagErrorClassifier();
  }

  /** @param failure fallo capturado al procesar el trabajo
   * @return {@code true} si conviene reintentar; {@code false} si va a DLQ */
  boolean isTransient(RuntimeException failure) {
    // Los fallos de persistencia se deciden acá y no en RagErrorClassifier: Spring
    // traduce los errores de JDBC a sus propias excepciones y el dominio no puede
    // importarlas (AGENTS.md §4.B). Un deadlock, un lock agotado o un pool
    // saturado se curan solos; uno estructural consume los intentos y cae a DLQ.
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof DataAccessException) {
        return true;
      }
    }
    return classifier.isTransient(failure);
  }

  /** @param failure fallo capturado
   * @return código estable para {@code last_error}, sin mensajes ni URLs */
  String lastErrorCode(RuntimeException failure) {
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

  /** @param failure fallo que ya se decidió permanente
   * @return código estable para el campo {@code details} del evento */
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

  /** @param failure fallo capturado al procesar el trabajo
   * @return {@code true} si es un rechazo por calidad, recuperable */
  static boolean isQualityFailure(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof IngestionQualityBelowThresholdException) {
        return true;
      }
    }
    return false;
  }

  /** @param failure un eslabón de la cadena de causas
   * @return el código estable, o {@code null} si el tipo no lo determina */
  private static String codeFor(Throwable failure) {
    return switch (failure) {
      case InvalidDocumentSourceException invalid -> RagIngestionJobWorker.INVALID_SOURCE;
      case MaterialRejectionException rejection -> rejection.getCode();
      case TranscriptNotFoundException missing -> RagIngestionJobWorker.TRANSCRIPT_UNAVAILABLE;
      case HtmlExtractionException html ->
          isClientError(html.httpStatus())
              ? RagIngestionJobWorker.SOURCE_REJECTED
              : RagIngestionJobWorker.SOURCE_UNREACHABLE;
      case CourseContentException content ->
          isClientError(content.httpStatus())
              ? RagIngestionJobWorker.GATEWAY_REJECTED
              : RagIngestionJobWorker.GATEWAY_UNREACHABLE;
      case ObjectDownloadException download ->
          isClientError(download.httpStatus())
              ? RagIngestionJobWorker.SOURCE_REJECTED
              : RagIngestionJobWorker.SOURCE_UNREACHABLE;
      default -> null;
    };
  }

  /** @param httpStatus status HTTP observado
   * @return {@code true} si es de la familia 4xx */
  private static boolean isClientError(int httpStatus) {
    return httpStatus >= HTTP_CLIENT_ERROR_MIN && httpStatus < HTTP_CLIENT_ERROR_MAX;
  }
}
