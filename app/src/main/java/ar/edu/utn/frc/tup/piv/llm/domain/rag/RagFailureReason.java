package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/**
 * Causa raíz cerrada de un fallo de ingesta (HU #4008, tareas #4009 y #4011).
 * Es el único conjunto de valores que puede tomar la etiqueta {@code reason} de
 * la métrica {@code llm.rag.ingestion.failures}: cardinalidad cerrada, sin
 * identificadores ni mensajes dinámicos.
 */
public enum RagFailureReason {
  /** No se pudo contactar el origen (descarga, URL o transcripción). */
  DOWNLOAD_ERROR("download_error"),
  /** Documento corrupto, no estructurado o protegido. */
  CORRUPTED_DOCUMENT("corrupted_document"),
  /** Material rechazado por no superar el umbral de calidad. */
  QUALITY_BELOW_THRESHOLD("quality_threshold"),
  /** Fallo del motor OCR (Tesseract). */
  OCR_ERROR("ocr_error"),
  /** Error de persistencia en pgvector / base. */
  STORAGE_ERROR("storage_error"),
  /** Causa no reconocida: cierra la cardinalidad del tag. */
  UNKNOWN("unknown");

  /** Valor cerrado de la etiqueta {@code reason} en Prometheus. */
  private final String tagValue;

  /** @param tag valor de la etiqueta {@code reason} */
  RagFailureReason(String tag) {
    this.tagValue = tag;
  }

  /** @return valor cerrado de la etiqueta {@code reason} */
  public String tag() {
    return tagValue;
  }

  /**
   * Mapea el código estable del worker al motivo raíz.
   *
   * @param details código estable del tipo de fallo del worker
   * @return la causa raíz cerrada; {@link #UNKNOWN} si no hay correspondencia
   */
  public static RagFailureReason fromDetails(String details) {
    if (details == null) {
      return UNKNOWN;
    }
    return switch (details) {
      case "INVALID_SOURCE" -> CORRUPTED_DOCUMENT;
      case "TRANSCRIPT_UNAVAILABLE",
              "TRANSCRIPT_BLOCKED",
              "SOURCE_UNREACHABLE",
              "SOURCE_REJECTED",
              "GATEWAY_UNREACHABLE",
              "GATEWAY_REJECTED",
              "OBJECT_NOT_FOUND",
              "OBJECT_ACCESS_DENIED",
              "RETRIES_EXHAUSTED" -> DOWNLOAD_ERROR;
      case "QUALITY_BELOW_THRESHOLD", "QUALITY_CHECK_FAILED" -> QUALITY_BELOW_THRESHOLD;
      case "DATABASE_ERROR" -> STORAGE_ERROR;
      default -> UNKNOWN;
    };
  }
}
