package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentPasswordProtectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFailureDiagnostic;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Resuelve el diagnóstico granular de fallos de indexación de material. */
public final class MaterialFailureDiagnosticResolver {

  /** Sub-código de contraseña. */
  static final String SUB_PASSWORD_PROTECTED = "DOCUMENT_PASSWORD_PROTECTED";
  /** Sub-código de fuente inalcanzable. */
  static final String SUB_SOURCE_UNREACHABLE = "SOURCE_UNREACHABLE";
  /** Sub-código de acceso denegado. */
  static final String SUB_SOURCE_ACCESS_DENIED = "SOURCE_ACCESS_DENIED";
  /** Sub-código de subtítulos no disponibles. */
  static final String SUB_TRANSCRIPT_UNAVAILABLE = "TRANSCRIPT_UNAVAILABLE";
  /** Sub-código de servicio de embeddings no disponible. */
  static final String SUB_EMBEDDING_UNAVAILABLE = "EMBEDDING_UNAVAILABLE";

  /** Mensaje de recurso inaccesible. */
  private static final String MSG_UNREACHABLE =
      "El recurso o almacenamiento no se encuentra accesible.";
  /** Mensaje de acceso denegado. */
  private static final String MSG_ACCESS_DENIED =
      "El acceso al recurso fue denegado o requiere credenciales.";
  /** Mensaje de transcripción no disponible. */
  private static final String MSG_TRANSCRIPT_UNAVAILABLE =
      "El video no posee subtítulos o transcripción accesible.";

  /** Mapa de diagnósticos conocidos por sub-código o detalle. */
  private static final Map<String, MaterialFailureDiagnostic> DIAGNOSTICS = createDiagnosticsMap();

  private MaterialFailureDiagnosticResolver() { }

  private static Map<String, MaterialFailureDiagnostic> createDiagnosticsMap() {
    Map<String, MaterialFailureDiagnostic> map = new HashMap<>();
    put(map, SUB_PASSWORD_PROTECTED, MaterialIndexingFailureReason.INVALID_FILE,
        "El archivo está protegido con contraseña. Subí una copia sin cifrar para poder indexarlo.");
    put(map, "TRANSCRIPT_UNAVAILABLE", MaterialIndexingFailureReason.INVALID_FILE,
        MSG_TRANSCRIPT_UNAVAILABLE);
    put(map, "VIDEO_DISABLED", MaterialIndexingFailureReason.INVALID_FILE,
        MSG_TRANSCRIPT_UNAVAILABLE);
    put(map, "PPT_SLIDES_LOW_TEXT", MaterialIndexingFailureReason.QUALITY_CHECK_FAILED,
        "La presentación contiene muy poco texto legible. Si incluye imágenes de código"
            + " o diagramas, la IA no puede leerlos sin transcripción textual.");
    put(map, "SPREADSHEET_UNRESOLVED_FORMULAS", MaterialIndexingFailureReason.QUALITY_CHECK_FAILED,
        "La planilla contiene fórmulas sin evaluar o errores de celda sin valores cacheados.");
    put(map, "TABULAR_DATA_NO_TEXT", MaterialIndexingFailureReason.QUALITY_CHECK_FAILED,
        "La planilla o tabla no contiene texto semántico suficiente para indexar.");
    put(map, "CODE_FILE_MINIFIED", MaterialIndexingFailureReason.INVALID_FILE,
        "El archivo de código contiene líneas minificadas (>2000 caracteres) y fue excluido.");
    put(map, "SPA_REQUIRES_JAVASCRIPT", MaterialIndexingFailureReason.INVALID_FILE,
        "La página web es una SPA y no renderiza contenido estático sin ejecutar JavaScript.");
    put(map, "SECTION_EMPTY_OR_DRAFT", MaterialIndexingFailureReason.QUALITY_CHECK_FAILED,
        "La sección de la unidad está vacía o en estado borrador sin contenido sustantivo.");
    put(map, "DIAGRAM_WITHOUT_TEXT", MaterialIndexingFailureReason.INVALID_FILE,
        "El diagrama contiene texto disperso que requiere OCR textual.");
    put(map, "IMAGE_CODE_SCREENSHOT", MaterialIndexingFailureReason.INVALID_FILE,
        "La imagen parece ser una captura de pantalla de código. Subí el código en formato texto.");
    put(map, "SOURCE_UNREACHABLE", MaterialIndexingFailureReason.OBJECT_NOT_FOUND,
        MSG_UNREACHABLE);
    put(map, "GATEWAY_UNREACHABLE", MaterialIndexingFailureReason.OBJECT_NOT_FOUND,
        MSG_UNREACHABLE);
    put(map, "OBJECT_NOT_FOUND", MaterialIndexingFailureReason.OBJECT_NOT_FOUND,
        MSG_UNREACHABLE);
    put(map, "SOURCE_ACCESS_DENIED", MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED,
        MSG_ACCESS_DENIED);
    put(map, "GATEWAY_REJECTED", MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED,
        MSG_ACCESS_DENIED);
    put(map, "OBJECT_ACCESS_DENIED", MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED,
        MSG_ACCESS_DENIED);
    put(map, "SOURCE_REJECTED", MaterialIndexingFailureReason.OBJECT_ACCESS_DENIED,
        MSG_ACCESS_DENIED);
    put(map, "SIZE_LIMIT_EXCEEDED", MaterialIndexingFailureReason.SIZE_LIMIT_EXCEEDED,
        "El archivo supera el límite de tamaño permitido.");
    return Map.copyOf(map);
  }

  private static void put(
      Map<String, MaterialFailureDiagnostic> map,
      String code,
      MaterialIndexingFailureReason reason,
      String hint) {
    map.put(code, new MaterialFailureDiagnostic(reason.name(), code, hint));
  }

  /** @param failure fallo de ingesta
   * @return diagnóstico granular */
  public static MaterialFailureDiagnostic diagnosticFor(RuntimeException failure) {
    if (failure == null) {
      return defaultDiagnostic();
    }
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      MaterialFailureDiagnostic match = matchCause(cause);
      if (match != null) {
        return match;
      }
    }
    String details = RagJobFailureClassifier.stableDetails(failure);
    return diagnosticFromDetails(details, failure.getMessage());
  }

  private static MaterialFailureDiagnostic defaultDiagnostic() {
    return new MaterialFailureDiagnostic(
        MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE.name(),
        "UNKNOWN_ERROR",
        "Ocurrió un error inesperado al procesar el material.");
  }

  private static MaterialFailureDiagnostic matchCause(Throwable cause) {
    if (isPasswordProtected(cause)) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.INVALID_FILE.name(),
          SUB_PASSWORD_PROTECTED,
          "El archivo está protegido con contraseña. Subí una copia sin cifrar para poder indexarlo.");
    }
    if (cause instanceof TranscriptNotFoundException) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.INVALID_FILE.name(),
          SUB_TRANSCRIPT_UNAVAILABLE,
          "El video no posee subtítulos o transcripción accesible.");
    }
    if (cause instanceof IngestionQualityBelowThresholdException quality) {
      if (quality.failedRules().contains("TABULAR_DATA_NO_TEXT")) {
        return DIAGNOSTICS.get("TABULAR_DATA_NO_TEXT");
      }
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.QUALITY_CHECK_FAILED.name(),
          "IMAGE_WITHOUT_TEXT",
          "El documento o imagen no contiene suficiente texto legible para indexar.");
    }
    if (cause instanceof MaterialRejectionException rejection) {
      return diagnosticForRejection(rejection);
    }
    if (cause instanceof EmbeddingConfigurationException || cause instanceof InvalidEmbeddingException) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE.name(),
          SUB_EMBEDDING_UNAVAILABLE,
          "El servicio de embeddings no está disponible momentáneamente. Se reintentará.");
    }
    return matchHttpCause(cause);
  }

  private static boolean isPasswordProtected(Throwable cause) {
    if (cause instanceof DocumentPasswordProtectedException) {
      return true;
    }
    if (cause instanceof InvalidDocumentSourceException && cause.getMessage() != null) {
      return cause.getMessage().toLowerCase(Locale.ROOT).contains("protegido con contrasena");
    }
    return false;
  }

  private static MaterialFailureDiagnostic matchHttpCause(Throwable cause) {
    if (cause instanceof ObjectDownloadException download) {
      return HttpExtractionErrorResolver.diagnosticForDownload(download);
    }
    if (cause instanceof HtmlExtractionException html) {
      if (html.getCause() != null && html.getCause().getMessage() != null
          && html.getCause().getMessage().startsWith("SPA_REQUIRES_JAVASCRIPT:")) {
        return DIAGNOSTICS.get("SPA_REQUIRES_JAVASCRIPT");
      }
      return HttpExtractionErrorResolver.diagnosticForHtml(html);
    }
    if (cause instanceof RepositoryExtractionException repository) {
      return HttpExtractionErrorResolver.diagnosticForRepository(repository);
    }
    if (cause instanceof CourseContentException content) {
      return HttpExtractionErrorResolver.diagnosticForCourseContent(content);
    }
    return null;
  }

  private static MaterialFailureDiagnostic diagnosticForRejection(MaterialRejectionException rejection) {
    String sub = rejection.subReason();
    String hint = rejection.humanHint();
    String code = rejection.code();
    if (sub != null && hint != null) {
      MaterialIndexingFailureReason reason =
          MaterialIndexingFailureReason.fromDetails(code != null ? code : sub);
      return new MaterialFailureDiagnostic(reason.name(), sub, hint);
    }
    return diagnosticFromDetails(code != null ? code : rejection.getMessage(), rejection.getMessage());
  }

  /** @param details código estable
   * @param message mensaje opcional
   * @return diagnóstico */
  static MaterialFailureDiagnostic diagnosticFromDetails(String details, String message) {
    if (details == null) {
      return new MaterialFailureDiagnostic(
          MaterialIndexingFailureReason.EMBEDDING_UNAVAILABLE.name(),
          SUB_EMBEDDING_UNAVAILABLE,
          "Ocurrió un error interno al indexar el material.");
    }
    MaterialFailureDiagnostic match = DIAGNOSTICS.get(details);
    if (match != null) {
      return match;
    }
    return new MaterialFailureDiagnostic(
        MaterialIndexingFailureReason.fromDetails(details).name(),
        details,
        message != null && !message.isBlank() ? message : "Error en el procesamiento del material.");
  }
}
