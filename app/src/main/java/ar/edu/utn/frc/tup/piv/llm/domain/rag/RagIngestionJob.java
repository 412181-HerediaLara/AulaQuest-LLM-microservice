package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Trabajo de ingesta asíncrona de un material del curso (HU 4477).
 * @param identity identidad y cohorte del trabajo
 * @param source datos del material a procesar
 * @param progress estado y resultado del trabajo
 * @param section contenido de sección inline, o {@code null} */
public record RagIngestionJob(
    Identity identity, Source source, Progress progress, SectionContent section) {

  /** Constructor compacto que valida invariantes básicas del agregado. */
  public RagIngestionJob {
    if (identity == null) {
      throw new IllegalArgumentException("identity no puede ser nula");
    }
    if (source == null) {
      throw new IllegalArgumentException("source no puede ser nula");
    }
    if (progress == null) {
      throw new IllegalArgumentException("progress no puede ser nula");
    }
  }

  /** Constructor compatible sin contenido inline de sección.
   * @param identityArg identidad y cohorte del trabajo
   * @param sourceArg datos del material a procesar
   * @param progressArg estado y resultado del trabajo */
  public RagIngestionJob(Identity identityArg, Source sourceArg, Progress progressArg) {
    this(identityArg, sourceArg, progressArg, null);
  }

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
      String sourceRef,
      String sourcePath,
      String license,
      String resolvedRevision,
      UUID uploadedBy) {

    /** @param contentIdArg identidad del material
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
          null, null, null, null, null, null, null, null, null, null, null, null, null);
    }


    /** @param revision revisión resuelta del repositorio, o {@code null}
     * @return una copia con {@code sourceRef} fijado a la revisión resuelta */
    public Source conRevision(String revision) {
      return new Source(
          contentId, sourceType, url, transcriptUrl, version, correlation, objectRef, contentHash,
          mediaType, fileName, sizeBytes, unit, topic, language,
          sourceRef, sourcePath, license, revision, uploadedBy);
    }
  }

  public record Progress(
      RagJobState state, int attempts, UUID documentId, String lastError,
      OffsetDateTime createdAt, OffsetDateTime updatedAt, OffsetDateTime claimGeneration) {

    /** Constructor compatible con lecturas sin generación persistida. */
    public Progress(RagJobState stateArg, int attemptsArg, UUID documentIdArg, String lastErrorArg,
        OffsetDateTime createdAtArg, OffsetDateTime updatedAtArg) {
      this(stateArg, attemptsArg, documentIdArg, lastErrorArg, createdAtArg, updatedAtArg, null);
    }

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

  /** @return verdadero si el material corresponde a una sección editorial */
  public boolean isSection() {
    return sourceType() == SourceType.SECTION;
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

  /** @return rama, tag o commit pedido al repositorio, o {@code null} */
  public String sourceRef() {
    return source.sourceRef();
  }

  /** @return subdirectorio pedido del repositorio, o {@code null} */
  public String sourcePath() {
    return source.sourcePath();
  }

  /** @return licencia declarada del material, o {@code null} */
  public String license() {
    return source.license();
  }

  /** @return commit SHA resuelto al indexar, o {@code null} */
  public String resolvedRevision() {
    return source.resolvedRevision();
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

  /** @return usuario que subió el material, o {@code null} */
  public UUID uploadedBy() {
    return source.uploadedBy();
  }

  /** @return contenido inline del material, o {@code null} */
  public String inlineContent() {
    return section == null ? null : section.text();
  }

  /** @return formato del contenido inline (HTML, MARKDOWN), o {@code null} */
  public String inlineFormat() {
    return section == null ? null : section.format().name();
  }

  /** @return verdadero si el trabajo de sección contiene contenido no nulo ni vacío */
  public boolean hasSectionContent() {
    return section != null && section.text() != null && !section.text().isBlank();
  }
}
