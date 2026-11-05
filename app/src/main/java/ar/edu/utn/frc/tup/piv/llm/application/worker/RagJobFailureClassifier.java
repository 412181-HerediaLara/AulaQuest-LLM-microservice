package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentPasswordProtectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFailureDiagnostic;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagErrorClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import org.springframework.dao.DataAccessException;

/** Clasifica los fallos de un trabajo de ingesta: si conviene reintentar y qué
 * código estable se reporta. Se extrajo del worker para mantenerlo cohesivo. */
final class RagJobFailureClassifier {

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
          && download.httpStatus() == HttpExtractionErrorResolver.HTTP_NOT_FOUND) {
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
      case DocumentPasswordProtectedException pwd -> MaterialFailureDiagnosticResolver.SUB_PASSWORD_PROTECTED;
      case InvalidDocumentSourceException invalid ->
          (invalid.getMessage() != null
              && invalid.getMessage().toLowerCase(java.util.Locale.ROOT).contains("protegido con contrasena"))
              ? MaterialFailureDiagnosticResolver.SUB_PASSWORD_PROTECTED
              : RagIngestionJobWorker.INVALID_SOURCE;
      case MaterialRejectionException rejection ->
          rejection.subReason() != null ? rejection.subReason() : rejection.code();
      case TranscriptNotFoundException missing -> RagIngestionJobWorker.TRANSCRIPT_UNAVAILABLE;
      case TranscriptBlockedException blocked -> RagIngestionJobWorker.TRANSCRIPT_BLOCKED;
      case HtmlExtractionException html ->
          HttpExtractionErrorResolver.isClientError(html.httpStatus())
              ? RagIngestionJobWorker.SOURCE_REJECTED
              : RagIngestionJobWorker.SOURCE_UNREACHABLE;
      case CourseContentException content ->
          HttpExtractionErrorResolver.isClientError(content.httpStatus())
              ? RagIngestionJobWorker.GATEWAY_REJECTED
              : RagIngestionJobWorker.GATEWAY_UNREACHABLE;
      case ObjectDownloadException download -> HttpExtractionErrorResolver.downloadCode(download.httpStatus());
      case RepositoryExtractionException repository ->
          HttpExtractionErrorResolver.repositoryCode(repository.httpStatus());
      default -> null;
    };
  }

  /** @param failure fallo capturado durante la ingesta
   * @return diagnóstico granular con reason contractual, subReason y humanHint */
  static MaterialFailureDiagnostic diagnosticFor(RuntimeException failure) {
    return MaterialFailureDiagnosticResolver.diagnosticFor(failure);
  }

  /** @param details código estable de detalles
   * @param message mensaje de error o causa legible
   * @return diagnóstico con reason contractual, subReason y humanHint */
  static MaterialFailureDiagnostic diagnosticFromDetails(String details, String message) {
    return MaterialFailureDiagnosticResolver.diagnosticFromDetails(details, message);
  }
  static void reportQualityFailure(
      RagIngestionFailureReporter reporter, RagIngestionJob job, int attempts,
      String errorCode, RuntimeException failure) {
    MaterialFailureDiagnostic diagnostic = diagnosticFor(failure);
    String details = RagIngestionJobWorker.QUALITY_BELOW_THRESHOLD;
    if (isTabularDiagnostic(diagnostic)) {
      reporter.reportFailed(job, attempts, errorCode, details, diagnostic);
    } else {
      reporter.reportFailed(job, attempts, errorCode, details);
    }
  }

  static void reportTerminalFailure(
      RagIngestionFailureReporter reporter, RagIngestionJob job, int attempts,
      String errorCode, String details, RuntimeException failure) {
    MaterialFailureDiagnostic diagnostic = diagnosticFor(failure);
    if (isSpaDiagnostic(diagnostic)) {
      reporter.discardAndReport(job, attempts, errorCode, details, diagnostic);
    } else {
      reporter.discardAndReport(job, attempts, errorCode, details);
    }
  }

  private static boolean isTabularDiagnostic(MaterialFailureDiagnostic diagnostic) {
    return "TABULAR_DATA_NO_TEXT".equals(diagnostic.subReason());
  }

  private static boolean isSpaDiagnostic(MaterialFailureDiagnostic diagnostic) {
    return "SPA_REQUIRES_JAVASCRIPT".equals(diagnostic.subReason());
  }

}
