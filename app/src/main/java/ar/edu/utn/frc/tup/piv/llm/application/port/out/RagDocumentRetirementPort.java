package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.List;
import java.util.UUID;

/** Finds RAG document versions eligible for retirement. */
public interface RagDocumentRetirementPort {
  /** @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return non-retired versions of the material
   */
  List<RagDocument> findNotRetiredByContent(UUID courseCohortId, String contentId);

  /** @param courseCohortId owning cohort
   * @return all non-retired versions in the cohort
   */
  List<RagDocument> findNotRetiredByCourse(UUID courseCohortId);

  /** Documentos no retirados enlazados al material (dedup de contenido).
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return documentos enlazados al material */
  List<RagDocument> findLinkedToContent(UUID courseCohortId, String contentId);

  /** @param documentId documento canónico
   * @return cuántos materiales siguen enlazados al documento */
  long activeLinks(UUID documentId);

  /** Quita los enlaces de un material (antes de decidir si su documento se retira).
   * @param courseCohortId owning cohort
   * @param contentId material identifier */
  void removeLinksForContent(UUID courseCohortId, String contentId);

  /** Quita todos los enlaces de la cohorte.
   * @param courseCohortId owning cohort */
  void removeLinksForCourse(UUID courseCohortId);

  /** Documentos no retirados servidos por el material que se pueden retirar (no
   * los comparte otro material activo). Reemplaza el N+1 de contar enlaces.
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return documentos retirables del material */
  List<RagDocument> findRetireableByContent(UUID courseCohortId, String contentId);

  /** Huellas de los documentos servidos por el material (para tomar el candado
   * de contenido antes de retirar, C3).
   * @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return huellas distintas de los documentos del material */
  List<String> contentHashesForContent(UUID courseCohortId, String contentId);

  /** Toma el candado del contenido por huella (mismo key que el indexador).
   * @param courseCohortId owning cohort
   * @param contentHash huella del contenido */
  void lockContentHash(UUID courseCohortId, String contentHash);
}
