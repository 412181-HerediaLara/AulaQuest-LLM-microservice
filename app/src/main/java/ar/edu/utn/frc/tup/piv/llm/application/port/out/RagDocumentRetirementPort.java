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
}
