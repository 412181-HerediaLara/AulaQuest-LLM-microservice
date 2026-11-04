package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFailureDiagnostic;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;

/**
 * Resuelve códigos estables y diagnósticos para errores de extracción HTTP.
 */
final class HttpExtractionErrorResolver {

  /** Código HTTP 404 Not Found. */
  static final int HTTP_NOT_FOUND = 404;
  /** Código HTTP 413 Payload Too Large. */
  static final int HTTP_PAYLOAD_TOO_LARGE = 413;
  /** Mínimo de status de cliente 4xx. */
  static final int HTTP_CLIENT_ERROR_MIN = 400;
  /** Límite superior de status de cliente 4xx. */
  static final int HTTP_CLIENT_ERROR_MAX = 500;

  private HttpExtractionErrorResolver() { }

  /**
   * @param httpStatus status HTTP
   * @return {@code true} si es 4xx
   */
  static boolean isClientError(int httpStatus) {
    return httpStatus >= HTTP_CLIENT_ERROR_MIN && httpStatus < HTTP_CLIENT_ERROR_MAX;
  }

  /**
   * @param httpStatus status HTTP
   * @return código de error del repositorio
   */
  static String repositoryCode(int httpStatus) {
    if (httpStatus == HTTP_NOT_FOUND) {
      return RagIngestionJobWorker.OBJECT_NOT_FOUND;
    }
    if (httpStatus > 0 && httpStatus < HTTP_CLIENT_ERROR_MAX) {
      return RagIngestionJobWorker.SOURCE_REJECTED;
    }
    return RagIngestionJobWorker.SOURCE_UNREACHABLE;
  }

  /**
   * @param httpStatus status HTTP
   * @return código de error de descarga
   */
  static String downloadCode(int httpStatus) {
    if (httpStatus == HTTP_NOT_FOUND) {
      return RagIngestionJobWorker.OBJECT_NOT_FOUND;
    }
    if (httpStatus == HTTP_PAYLOAD_TOO_LARGE) {
      return RagIngestionJobWorker.SIZE_LIMIT_EXCEEDED;
    }
    if (httpStatus > 0 && httpStatus < HTTP_CLIENT_ERROR_MAX) {
      return RagIngestionJobWorker.OBJECT_ACCESS_DENIED;
    }
    return RagIngestionJobWorker.SOURCE_UNREACHABLE;
  }

  /**
   * @param download excepción de descarga
   * @return diagnóstico de fallo
   */
  static MaterialFailureDiagnostic diagnosticForDownload(ObjectDownloadException download) {
    if (download.httpStatus() == HTTP_NOT_FOUND) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name(),
          MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE,
          "El objeto no fue encontrado en el almacenamiento (404).");
    }
    if (download.httpStatus() == HTTP_PAYLOAD_TOO_LARGE) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.SIZE_LIMIT_EXCEEDED.name(),
          "SIZE_LIMIT_EXCEEDED",
          "El material supera el límite de tamaño permitido.");
    }
    if (isClientError(download.httpStatus())) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name(),
          MaterialFailureDiagnosticResolver.SUB_SOURCE_ACCESS_DENIED,
          "El acceso al almacenamiento fue denegado (URL vencida o sin permisos).");
    }
    return new MaterialFailureDiagnostic(
        MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name(),
        MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE,
        "El almacenamiento no responde o se encuentra inaccesible.");
  }

  /**
   * @param html excepción de extracción HTML
   * @return diagnóstico de fallo
   */
  static MaterialFailureDiagnostic diagnosticForHtml(HtmlExtractionException html) {
    if (isClientError(html.httpStatus())) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name(),
          MaterialFailureDiagnosticResolver.SUB_SOURCE_ACCESS_DENIED,
          "El acceso al enlace web fue denegado (401/403 o requiere login).");
    }
    return new MaterialFailureDiagnostic(
        MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name(),
        MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE,
        "El enlace web no se encuentra disponible (404 o timeout).");
  }

  /**
   * @param repository excepción de repositorio GitHub
   * @return diagnóstico de fallo
   */
  static MaterialFailureDiagnostic diagnosticForRepository(RepositoryExtractionException repository) {
    if (repository.httpStatus() == HTTP_NOT_FOUND) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name(),
          MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE,
          "El repositorio o recurso no fue encontrado en GitHub (404).");
    }
    if (isClientError(repository.httpStatus())) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name(),
          MaterialFailureDiagnosticResolver.SUB_SOURCE_ACCESS_DENIED,
          "El acceso al repositorio de GitHub fue denegado o requiere autenticación.");
    }
    return new MaterialFailureDiagnostic(
        MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name(),
        MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE,
        "El repositorio de GitHub no responde o se agotaron los reintentos.");
  }

  /**
   * @param content excepción de contenido de cursos
   * @return diagnóstico de fallo
   */
  static MaterialFailureDiagnostic diagnosticForCourseContent(CourseContentException content) {
    if (isClientError(content.httpStatus())) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED.name(),
          MaterialFailureDiagnosticResolver.SUB_SOURCE_ACCESS_DENIED,
          "El servicio de Cursos denegó la descarga del contenido.");
    }
    return new MaterialFailureDiagnostic(
        MaterialIndexingFailureReason.OBJECT_NOT_FOUND.name(),
        MaterialFailureDiagnosticResolver.SUB_SOURCE_UNREACHABLE,
        "El servicio de Cursos no responde o el contenido no está disponible.");
  }
}
