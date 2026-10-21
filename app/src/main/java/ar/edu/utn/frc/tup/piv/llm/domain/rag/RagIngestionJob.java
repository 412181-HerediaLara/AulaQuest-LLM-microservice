package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Trabajo de ingesta asíncrona de un material del curso (HU 4477).
 * @param identity identidad y cohorte del trabajo
 * @param source datos del material a procesar
 * @param progress estado y resultado del trabajo */
public record RagIngestionJob(Identity identity, Source source, Progress progress) {

  /** @param id identificador del trabajo
   * @param courseCohortId cohorte propietaria (clave de partición) */
  public record Identity(UUID id, UUID courseCohortId) { }

  /** @param traceparent contexto de traza propagado, o {@code null}
   * @param requestId identificador de la petición que originó el trabajo */
  public record Correlation(String traceparent, String requestId) { }

  // Material a procesar: identidad, tipo, fuente y descriptor de referencia.
  public record Source(
      String contentId,
      SourceType sourceType,
      String url,
      String transcriptUrl,
      int version,
      Correlation correlation,
      String objectRef,
      String contentHash,
      String mediaType,
      String fileName,
      Long sizeBytes,
      String unit,
      String topic,
      String language,
      MaterialPlacement placement) {

    /** Constructor de compatibilidad sin ubicación de unidad (HU 11990).
     * @param contentIdArg identidad del material
     * @param sourceTypeArg tipo de origen
     * @param urlArg fuente a descargar
     * @param transcriptUrlArg transcripción de Cursos, o {@code null}
     * @param versionArg versión del material
     * @param correlationArg trazabilidad del trabajo
     * @param objectRefArg referencia al objeto en el almacén
     * @param contentHashArg huella del contenido
     * @param mediaTypeArg tipo MIME del archivo
     * @param fileNameArg nombre visible del archivo
     * @param sizeBytesArg tamaño del archivo en bytes
     * @param unitArg unidad del material, texto libre
     * @param topicArg tema del material, texto libre
     * @param languageArg idioma del material */
    public Source(
        String contentIdArg,
        SourceType sourceTypeArg,
        String urlArg,
        String transcriptUrlArg,
        int versionArg,
        Correlation correlationArg,
        String objectRefArg,
        String contentHashArg,
        String mediaTypeArg,
        String fileNameArg,
        Long sizeBytesArg,
        String unitArg,
        String topicArg,
        String languageArg) {
      this(
          contentIdArg, sourceTypeArg, urlArg, transcriptUrlArg, versionArg, correlationArg,
          objectRefArg, contentHashArg, mediaTypeArg, fileNameArg, sizeBytesArg,
          unitArg, topicArg, languageArg, null);
    }

    /** Constructor de compatibilidad mínimo: solo la identidad y la trazabilidad.
     * @param contentIdArg identidad del material
     * @param sourceTypeArg tipo de origen
     * @param urlArg fuente a descargar
     * @param transcriptUrlArg transcripción de Cursos, o {@code null}
     * @param versionArg versión del material
     * @param correlationArg trazabilidad del trabajo */
    public Source(
        String contentIdArg,
        SourceType sourceTypeArg,
        String urlArg,
        String transcriptUrlArg,
        int versionArg,
        Correlation correlationArg) {
      this(
          contentIdArg, sourceTypeArg, urlArg, transcriptUrlArg, versionArg, correlationArg,
          null, null, null, null, null, null, null, null, null);
    }
  }

  /** @param state estado actual del trabajo
   * @param attempts intentos consumidos hasta el momento
   * @param documentId documento indexado cuando el trabajo terminó bien
   * @param lastError último error registrado, si lo hubo
   * @param createdAt instante de creación del trabajo, o {@code null} si no se leyó
   * @param updatedAt instante de la última transición, o {@code null} si no se leyó */
  public record Progress(
      RagJobState state, int attempts, UUID documentId, String lastError,
      OffsetDateTime createdAt, OffsetDateTime updatedAt) {

    /** Constructor de compatibilidad sin marcas temporales (HU #4008).
     * @param stateArg estado actual del trabajo
     * @param attemptsArg intentos consumidos hasta el momento
     * @param documentIdArg documento indexado cuando el trabajo terminó bien
     * @param lastErrorArg último error registrado, si lo hubo */
    public Progress(
        RagJobState stateArg, int attemptsArg, UUID documentIdArg, String lastErrorArg) {
      this(stateArg, attemptsArg, documentIdArg, lastErrorArg, null, null);
    }
  }

  /** @return identificador del trabajo */
  public UUID id() {
    return identity.id();
  }

  /** @return cohorte propietaria */
  public UUID courseCohortId() {
    return identity.courseCohortId();
  }

  /** @return identidad del material en Tema 02 */
  public String contentId() {
    return source.contentId();
  }

  /** @return tipo de origen del material */
  public SourceType sourceType() {
    return source.sourceType();
  }

  /** @return URL externa a procesar */
  public String url() {
    return source.url();
  }

  /** @return transcripción de Cursos para un VIDEO, o {@code null} */
  public String transcriptUrl() {
    return source.transcriptUrl();
  }

  /** @return versión del material en Tema 02 */
  public int version() {
    return source.version();
  }

  /** @return contexto de traza propagado al trabajo, o {@code null} */
  public String traceparent() {
    return source.correlation() == null ? null : source.correlation().traceparent();
  }

  /** @return identificador de la petición que originó el trabajo, o {@code null} */
  public String requestId() {
    return source.correlation() == null ? null : source.correlation().requestId();
  }

  /** @return estado actual del trabajo */
  public RagJobState state() {
    return progress.state();
  }

  /** @return intentos consumidos */
  public int attempts() {
    return progress.attempts();
  }

  /** @return documento indexado, si el trabajo terminó bien */
  public UUID documentId() {
    return progress.documentId();
  }

  /** @return último error registrado, si lo hubo */
  public String lastError() {
    return progress.lastError();
  }

  /** @return instante de creación, o {@code null} si no se leyó */
  public OffsetDateTime createdAt() {
    return progress.createdAt();
  }

  /** @return instante de la última transición, o {@code null} si no se leyó */
  public OffsetDateTime updatedAt() {
    return progress.updatedAt();
  }
}
