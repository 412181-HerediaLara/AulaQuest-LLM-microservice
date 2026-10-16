package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads RAG documents authorized for a chat request. */
public interface RagChatDocumentQueryPort {
  /** @param courseCohortId owning cohort
   * @return active documents for the cohort
   */
  List<RagDocument> findActiveByCourse(UUID courseCohortId);

  /** @param id document identifier
   * @return matching document when present
   */
  Optional<RagDocument> findById(UUID id);
}
