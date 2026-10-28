package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagErrorClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import org.springframework.dao.DataAccessException;

/** Clasifica los fallos de un trabajo de ingesta: si conviene reintentar y qué
 * código estable se reporta. Se extrajo del worker para mantenerlo cohesivo. */
final class RagJobFailureClassifier {

  /** Primer status de la familia 4xx (fallo del cliente). */
  private static final int HTTP_CLIENT_ERROR_MIN = 400;
  /** Límite superior de la familia 4xx. */
  private static final int HTTP_CLIENT_ERROR_MAX = 500;
  /** Objeto inexistente en el almacenamiento (404 / NoSuchKey). */
  private static final int HTTP_NOT_FOUND = 404;
  /** Cuerpo descargado por encima del tope. */
  private static final int HTTP_PAYLOAD_TOO_LARGE = 413;

  /** Clasificador de fallos del dominio. */
  private final RagErrorClassifier classifier;

  /** Crea el clasificador. */
  RagJobFailureClassifier() {
    this.classifier = new RagErrorClassifier();
  }

  /** @param failure fallo capturado al procesar el trabajo
   * @return {@code true} si conviene reintentar; {@code false} si va a DLQ */
  boolean isTransient(RuntimeException failure) {
    // Los fallos de persistencia se deciden acá y no en RagErrorClassifier:
    // Spring
    // traduce los errores de JDBC a sus propias excepciones y el dominio no
    // puede
    // importarlas (AGENTS.md §4.B). Un deadlock, un lock agotado o un pool
    // saturado se curan solos; uno estructural consume los intentos y cae a
    // DLQ.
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
      if (cause instanceof EmbeddingConfigurationException) {
        return "EMBEDDING_CONFIG_ERROR";
      }
      if (cause instanceof InvalidEmbeddingException) {
        return "INVALID_EMBEDDING";
      }
      if (cause instanceof DataAccessException) {
        return "DATABASE_ERROR";
      }
    }
    return stableDetails(failure);
  }

  /** @param failure fallo capturado al procesar el trabajo
   * @return {@code true} si es un fallo permanente del modelo de embeddings
   *     (configuración inválida o vector de dimensión incorrecta) */
  boolean isPermanentEmbeddingFailure(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof EmbeddingConfigurationException
          || cause instanceof InvalidEmbeddingException) {
        return true;
      }
    }
    return false;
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

  /** @param failure fallo transitorio que agotó los reintentos
   * @return el código del fallo cuando lo identifica (un 404 que nunca
   *     apareció es {@code OBJECT_NOT_FOUND}, #7607); si no,
   *     {@code RETRIES_EXHAUSTED} */
  static String exhaustedDetails(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof ObjectDownloadException download
          && download.httpStatus() == HTTP_NOT_FOUND) {
        return RagIngestionJobWorker.OBJECT_NOT_FOUND;
      }
      if (cause instanceof TranscriptBlockedException) {
        return RagIngestionJobWorker.TRANSCRIPT_BLOCKED;
      }
    }
    return RagIngestionJobWorker.RETRIES_EXHAUSTED;
  }

  /** @param failure fallo capturado al procesar el trabajo
   * @return {@code true} si la cohorte dejó de poder vectorizar durante el job
   *     (cambio de modo IA), que se difiere en lugar de descartarse */
  static boolean isCourseAiDisabled(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof CourseAiDisabledException) {
        return true;
      }
    }
    return false;
  }

  /** @param failure fallo capturado al procesar el trabajo
   * @return {@code true} si la cadena de causas es un bloqueo del proveedor
   *     de captions */
  static boolean isTranscriptBlocked(RuntimeException failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof TranscriptBlockedException) {
        return true;
      }
    }
    return false;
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
      case MaterialRejectionException rejection -> rejection.code();
      case TranscriptNotFoundException missing -> RagIngestionJobWorker.TRANSCRIPT_UNAVAILABLE;
      case TranscriptBlockedException blocked -> RagIngestionJobWorker.TRANSCRIPT_BLOCKED;
      case HtmlExtractionException html ->
          isClientError(html.httpStatus())
              ? RagIngestionJobWorker.SOURCE_REJECTED
              : RagIngestionJobWorker.SOURCE_UNREACHABLE;
      case CourseContentException content ->
          isClientError(content.httpStatus())
              ? RagIngestionJobWorker.GATEWAY_REJECTED
              : RagIngestionJobWorker.GATEWAY_UNREACHABLE;
      case ObjectDownloadException download -> downloadCode(download.httpStatus());
      case RepositoryExtractionException repository -> repositoryCode(repository.httpStatus());
      default -> null;
    };
  }

  /** @param httpStatus status observado al leer GitHub, o {@code 0} sin respuesta
   * @return el código estable del fallo */
  private static String repositoryCode(int httpStatus) {
    if (httpStatus == HTTP_NOT_FOUND) {
      return RagIngestionJobWorker.OBJECT_NOT_FOUND;
    }
    if (httpStatus > 0 && httpStatus < HTTP_CLIENT_ERROR_MAX) {
      return RagIngestionJobWorker.SOURCE_REJECTED;
    }
    return RagIngestionJobWorker.SOURCE_UNREACHABLE;
  }

  /** Códigos del contrato de ingesta por referencia para la descarga (#7607).
   * @param httpStatus status observado, o {@code 0} sin respuesta
   * @return el código estable del fallo */
  private static String downloadCode(int httpStatus) {
    if (httpStatus == HTTP_NOT_FOUND) {
      return RagIngestionJobWorker.OBJECT_NOT_FOUND;
    }
    if (httpStatus == HTTP_PAYLOAD_TOO_LARGE) {
      return RagIngestionJobWorker.SIZE_LIMIT_EXCEEDED;
    }
    // Vencida, firma inválida, destino fuera de la allowlist o redirect: el
    // objeto no es accesible con esta URL y Cursos debe republicar otra.
    if (httpStatus > 0 && httpStatus < HTTP_CLIENT_ERROR_MAX) {
      return RagIngestionJobWorker.OBJECT_ACCESS_DENIED;
    }
    return RagIngestionJobWorker.SOURCE_UNREACHABLE;
  }

  /** @param httpStatus status HTTP observado
   * @return {@code true} si es de la familia 4xx */
  private static boolean isClientError(int httpStatus) {
    return httpStatus >= HTTP_CLIENT_ERROR_MIN && httpStatus < HTTP_CLIENT_ERROR_MAX;
  }
}
