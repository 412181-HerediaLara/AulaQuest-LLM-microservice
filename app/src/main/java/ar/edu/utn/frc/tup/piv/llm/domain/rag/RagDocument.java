package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Fuente documental indexada para una cohorte.
 * @param identity identidad y pertenencia de la fuente
 * @param metadata datos del archivo y extracción
 * @param lifecycle estado de participación en búsquedas */
public record RagDocument(
    @JsonUnwrapped Identity identity,
    @JsonUnwrapped Metadata metadata,
    @JsonUnwrapped Lifecycle lifecycle) {

  /** Identidad y pertenencia de la fuente.
   * @param id identificador de la fuente
   * @param courseCohortId cohorte propietaria
   * @param uploadedAt instante de carga */
  public record Identity(UUID id, UUID courseCohortId, OffsetDateTime uploadedAt) { }

  // Datos del archivo y de su extracción (origen del material en Tema 02).
  public record Metadata(
      String fileName, long fileSizeBytes, int pageCount, int chunkCount, String previewText,
      String sourceType, int version, String contentId) {

    /** Constructor de compatibilidad sin metadatos de origen (HU #4008).
     * @param nameArg nombre original
     * @param sizeArg tamaño en bytes
     * @param pagesArg páginas extraídas
     * @param chunksArg fragmentos indexados
     * @param previewArg vista previa */
    public Metadata(
        String nameArg, long sizeArg, int pagesArg, int chunksArg, String previewArg) {
      this(nameArg, sizeArg, pagesArg, chunksArg, previewArg, null, 1, null);
    }
  }

  /** Estado de participación en búsquedas.
   * @param active indica si la fuente está activa */
  public record Lifecycle(boolean active) { }

  /** @return identificador de la fuente */
  public UUID id() {
    return identity.id();
  }

  /** @return cohorte propietaria */
  public UUID courseCohortId() {
    return identity.courseCohortId();
  }

  /** @return nombre original del archivo */
  public String fileName() {
    return metadata.fileName();
  }

  /** @return tamaño del archivo */
  public long fileSizeBytes() {
    return metadata.fileSizeBytes();
  }

  /** @return cantidad de páginas */
  public int pageCount() {
    return metadata.pageCount();
  }

  /** @return cantidad de fragmentos */
  public int chunkCount() {
    return metadata.chunkCount();
  }

  /** @return instante de carga */
  public OffsetDateTime uploadedAt() {
    return identity.uploadedAt();
  }

  /** @return vista previa */
  public String previewText() {
    return metadata.previewText();
  }

  /** @return si participa en búsquedas */
  public boolean active() {
    return lifecycle.active();
  }

  /** @return tipo de origen (FILE, LINK o VIDEO), o {@code null} si no se conoce */
  public String sourceType() {
    return metadata.sourceType();
  }

  /** @return versión del material en Tema 02 */
  public int version() {
    return metadata.version();
  }

  /** @return identidad del material en Tema 02, o {@code null} */
  public String contentId() {
    return metadata.contentId();
  }

  /** Retiro lógico (CA5 de `docs/historias/ep-09/h01.md`): la fuente deja de
   * participar en listados y búsquedas nuevas, pero su registro y sus chunks
   * se conservan para auditoría — nunca se traduce en un `DELETE`.
   * Idempotente: retirar una fuente ya retirada devuelve el mismo estado, no
   * es un error. */
  public RagDocument retire() {
    if (!active()) {
      return this;
    }
    return new RagDocument(
        identity, metadata, new Lifecycle(false));
  }

  /** Aislamiento por cohorte (`AGENTS.md` §2): una fuente solo es
   * visible/administrable desde su propio `courseCohortId`. */
  public boolean belongsTo(UUID courseCohortIdParam) {
    return courseCohortId() != null && courseCohortId().equals(courseCohortIdParam);
  }
}
