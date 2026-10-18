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
}
