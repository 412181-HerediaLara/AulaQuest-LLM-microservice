package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.Map;

/** Por qué una fuente propia no se pudo leer, dicho para el alumno y sin jerga
 * técnica, y si volver a intentar puede servir.
 * @param message qué pasó, en lenguaje natural
 * @param retryable si reintentar puede resolverlo sin cambiar la fuente */
public record NotebookFailure(String message, boolean retryable) {
  /** Mensaje de una falla de la plataforma: la fuente puede estar bien. */
  private static final NotebookFailure PLATFORM = new NotebookFailure(
      "Tuvimos un problema de nuestro lado al procesar la fuente. Tu archivo está bien:"
          + " probá de nuevo en unos minutos.", true);

  /** Motivo interno del worker → lo que se le dice al alumno. */
  private static final Map<String, NotebookFailure> BY_CODE = Map.ofEntries(
      terminal("DOCUMENT_PASSWORD_PROTECTED",
          "El archivo está protegido con contraseña. Subí una copia sin contraseña."),
      terminal("INVALID_FILE",
          "No pudimos leer el archivo. Puede estar dañado o no ser del tipo que indica su extensión."),
      terminal("UNSUPPORTED_MEDIA_TYPE",
          "Este tipo de archivo no se puede usar como fuente. Probá con PDF, Word, PowerPoint,"
              + " Excel, texto o Markdown."),
      terminal("SIZE_LIMIT_EXCEEDED", "El archivo pesa más de 20 MB. Probá dividirlo o comprimirlo."),
      terminal("IMAGE_WITHOUT_TEXT",
          "El documento casi no tiene texto legible. Si es un escaneo o fotos, necesitamos una"
              + " versión con texto."),
      terminal("QUALITY_CHECK_FAILED",
          "El documento casi no tiene texto legible. Si es un escaneo o fotos, necesitamos una"
              + " versión con texto."),
      terminal("NOTE_TOO_SHORT",
          "La nota tiene muy poco texto. Escribí un poco más para que el cuaderno pueda usarla."),
      terminal("PPT_SLIDES_LOW_TEXT",
          "La presentación tiene muy poco texto. Lo que está en imágenes no se puede leer."),
      terminal("TRANSCRIPT_UNAVAILABLE",
          "El video no tiene subtítulos disponibles, así que no podemos leer lo que dice."),
      terminal("VIDEO_DISABLED",
          "El video no tiene subtítulos disponibles, así que no podemos leer lo que dice."),
      terminal("SPA_REQUIRES_JAVASCRIPT",
          "No pudimos leer esa página porque carga su contenido de forma dinámica. Probá copiar el"
              + " texto en un archivo."),
      terminal("SOURCE_ACCESS_DENIED",
          "La página pide iniciar sesión o no permite el acceso. Solo podemos leer contenido"
              + " público."),
      retryable("SOURCE_UNREACHABLE",
          "No pudimos abrir el enlace. Revisá que la dirección sea correcta y que la página sea"
              + " pública."),
      retryable("PDF_GENERATION_FAILED",
          "No pudimos terminar el PDF porque el modelo no respondió. Las interacciones se devolvieron:"
              + " probá de nuevo en unos minutos."),
      retryable("PDF_CREDITS_EXHAUSTED",
          "El curso se quedó sin créditos mientras se armaba el PDF. Las interacciones se devolvieron:"
              + " probá de nuevo cuando el docente recargue."),
      retryable("PDF_STUDENT_KEY_FAILED",
          "Tu key no respondió mientras se armaba el PDF. Revisala en tu perfil y probá de nuevo."),
      terminal("PDF_NO_MATERIAL",
          "Tus fuentes no traen material para ninguna sección del resumen, así que no armamos el PDF."
              + " Elegí otras fuentes y pedí un resumen nuevo."),
      terminal("PDF_UNREADABLE",
          "No pudimos leer lo que pediste para este PDF. Las interacciones se devolvieron: pedí un resumen"
              + " nuevo y armá el PDF otra vez."));

  /** @param code motivo interno del worker, o {@code null}
   * @return lo que se le dice al alumno; un motivo desconocido es nuestro */
  public static NotebookFailure of(String code) {
    return code == null ? PLATFORM : BY_CODE.getOrDefault(code, PLATFORM);
  }

  /** @param code motivo interno del worker
   * @return si volver a intentar puede servir, sin cambiar la fuente */
  public static boolean isRetryable(String code) {
    return of(code).retryable();
  }

  private static Map.Entry<String, NotebookFailure> terminal(String code, String message) {
    return Map.entry(code, new NotebookFailure(message, false));
  }

  private static Map.Entry<String, NotebookFailure> retryable(String code, String message) {
    return Map.entry(code, new NotebookFailure(message, true));
  }
}
