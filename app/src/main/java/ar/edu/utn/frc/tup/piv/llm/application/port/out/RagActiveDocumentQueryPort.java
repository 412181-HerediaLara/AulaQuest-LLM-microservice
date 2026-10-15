package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.List;
import java.util.UUID;

/** Reads active RAG documents within a cohort. */
public interface RagActiveDocumentQueryPort {
  /** @param courseCohortId owning cohort
   * @return active documents visible to the cohort
   */
  List<RagDocument> findActiveByCourse(UUID courseCohortId);
}
