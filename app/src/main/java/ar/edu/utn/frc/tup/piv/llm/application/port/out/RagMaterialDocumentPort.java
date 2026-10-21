package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Document version operations used by the material indexer. */
public interface RagMaterialDocumentPort {
  /** Metadata pedagógica que pertenece al material (no al archivo canónico).
   * Un valor nulo conserva el existente en el vínculo; para borrarlo hay que
   * enviar cadena vacía.
   * @param fileName  nombre visible de la subida
   * @param unit      unidad del material, o {@code null}
   * @param topic     tema del material, o {@code null}
   * @param placement ubicación de unidad del material (HU 11990), o {@code null} */
  record MaterialMetadata(String fileName, String unit, String topic, MaterialPlacement placement) {

    /** Constructor de compatibilidad sin ubicación de unidad (HU 11990).
     * @param fileNameArg nombre visible de la subida
     * @param unitArg     unidad del material, o {@code null}
     * @param topicArg    tema del material, o {@code null} */
    public MaterialMetadata(String fileNameArg, String unitArg, String topicArg) {
      this(fileNameArg, unitArg, topicArg, null);
    }
  }

  /** @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return active version when present */
  Optional<Integer> activeVersion(UUID courseCohortId, String contentId);

  /** @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return active versions for the material */
  List<RagDocument> findActiveByContent(UUID courseCohortId, String contentId);

  /** @param courseCohortId owning cohort
   * @param contentId material identifier
   * @param hash content hash
   * @return matching indexed document when present */
  Optional<RagDocument> findByContentAndHash(UUID courseCohortId, String contentId, String hash);

  /** Documento no retirado de la cohorte con esa huella, sin importar el
   * {@code content_id} (dedup de contenido, spec Fase 2).
   * @param courseCohortId owning cohort
   * @param hash content hash
   * @return el documento canónico de esa huella, si ya fue indexado */
  Optional<RagDocument> findNotRetiredByCourseAndHash(UUID courseCohortId, String hash);

  /** Enlaza un material con el documento que lo sirve (dedup). Si {@code active},
   * el enlace pasa a ser el servido por el material (desactiva sus otros).
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @param documentId documento canónico
   * @param active si el material sirve ese documento */
  default void linkMaterial(
      UUID courseCohortId, String contentId, UUID documentId, boolean active) {
    linkMaterial(courseCohortId, contentId, documentId, active, null);
  }

  /** Persiste el vínculo y su metadata.
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @param documentId documento canónico
   * @param active si el material sirve ese documento
   * @param metadata metadata de la subida, o {@code null} */
  void linkMaterial(
      UUID courseCohortId,
      String contentId,
      UUID documentId,
      boolean active,
      MaterialMetadata metadata);

  /** Cambia la versión servida de un material a un documento existente (dedup):
   * desactiva las anteriores (liberando las compartidas) y enlaza al nuevo.
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @param documentId documento que pasa a servirse */
  default void switchActiveDocument(
      UUID courseCohortId, String contentId, UUID documentId) {
    switchActiveDocument(courseCohortId, contentId, documentId, null);
  }

  /** Cambia la versión servida conservando la metadata del material entrante.
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @param documentId documento que pasa a servirse
   * @param metadata metadata de la subida, o {@code null} para conservarla */
  void switchActiveDocument(
      UUID courseCohortId,
      String contentId,
      UUID documentId,
      MaterialMetadata metadata);

  /** Toma el candado del contenido por huella (mismo que el retiro), para
   * serializar dedup/indexación y retiro sobre el mismo contenido.
   * @param courseCohortId owning cohort
   * @param contentHash huella del contenido */
  void lockContent(UUID courseCohortId, String contentHash);

  /** Locks the material and rejects an existing matching version.
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @param hash content hash */
  void lockAndRequireNotIndexed(UUID courseCohortId, String contentId, String hash);

  /** Persists the indexed material.
   * @param document document metadata
   * @param source ingestion source
   * @param hash content hash
   * @return the persisted document */
  RagDocument saveMaterial(RagDocument document, RagIngestionJob.Source source, String hash);
}
