package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Motivo de {@code MATERIAL_INDEXING_FAILED}: los ocho códigos cerrados del
 * contrato de ingesta por referencia con Tema 02 (#7609). Los códigos internos
 * del worker son más finos y siguen alimentando {@code last_error} y las
 * métricas; acá se reducen a lo que Cursos puede accionar. */
public enum MaterialIndexingFailureReason {
  /** El objeto no existe en el almacenamiento, aun después de reintentar. */
  OBJECT_NOT_FOUND,
  /** URL vencida, firma inválida o destino no admitido: hay que republicar. */
  OBJECT_ACCESS_DENIED,
  /** El SHA-256 de lo descargado no coincide con el declarado. */
  HASH_MISMATCH,
  /** El material supera el tamaño máximo. */
  SIZE_LIMIT_EXCEEDED,
  /** El tipo declarado no se admite (solo PDF en esta etapa). */
  UNSUPPORTED_MEDIA_TYPE,
  /** El archivo no se puede leer: firma, contenido o formato inválidos. */
  INVALID_FILE,
  /** Falla de nuestro lado (embeddings, base o worker): el material puede
   * estar bien y conviene republicarlo más tarde, no pedir otro archivo.
   * También absorbe los fallos transitorios del almacenamiento que agotan los
   * reintentos (503, red): el contrato no tiene un código propio para ellos y
   * Cursos debe republicar, no pedir otro archivo. */
  EMBEDDING_UNAVAILABLE,
  /** El material no supera el umbral de calidad del RAG. */
  QUALITY_CHECK_FAILED;

  /** @param details código interno del worker
   * @return el motivo del contrato; un código desconocido es un fallo de
   *     plataforma, nunca uno del archivo */
  public static MaterialIndexingFailureReason fromDetails(String details) {
    if (details == null) {
      return EMBEDDING_UNAVAILABLE;
    }
    return switch (details) {
      case "OBJECT_NOT_FOUND", "SOURCE_UNREACHABLE", "GATEWAY_UNREACHABLE" -> OBJECT_NOT_FOUND;
      case "OBJECT_ACCESS_DENIED", "SOURCE_REJECTED", "GATEWAY_REJECTED" -> OBJECT_ACCESS_DENIED;
      case "HASH_MISMATCH" -> HASH_MISMATCH;
      case "SIZE_LIMIT_EXCEEDED" -> SIZE_LIMIT_EXCEEDED;
      case "UNSUPPORTED_MEDIA_TYPE" -> UNSUPPORTED_MEDIA_TYPE;
      case "INVALID_FILE", "INVALID_SOURCE", "TRANSCRIPT_UNAVAILABLE", "VIDEO_DISABLED",
          "DOCUMENT_PASSWORD_PROTECTED", "CODE_FILE_MINIFIED", "SPA_REQUIRES_JAVASCRIPT",
          "SPREADSHEET_UNRESOLVED_FORMULAS", "SECTION_EMPTY_OR_DRAFT" ->
          INVALID_FILE;
      // Un bloqueo/rate-limit del proveedor de captions es un fallo de
      // plataforma republicable, no un material inválido.
      case "TRANSCRIPT_BLOCKED" -> EMBEDDING_UNAVAILABLE;
      case "QUALITY_BELOW_THRESHOLD", "QUALITY_CHECK_FAILED", "IMAGE_WITHOUT_TEXT",
          "PPT_SLIDES_LOW_TEXT", "TABULAR_DATA_NO_TEXT" -> QUALITY_CHECK_FAILED;
      default -> EMBEDDING_UNAVAILABLE;
    };
  }
}
