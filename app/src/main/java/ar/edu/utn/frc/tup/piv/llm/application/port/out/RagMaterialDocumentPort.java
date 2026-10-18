package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Document version operations used by the material indexer. */
public interface RagMaterialDocumentPort {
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

  /** Enlaza un material con el documento que lo sirve (dedup de contenido).
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @param documentId documento canónico */
  void linkMaterial(UUID courseCohortId, String contentId, UUID documentId);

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
