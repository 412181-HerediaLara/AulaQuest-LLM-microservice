package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads active RAG documents and benchmark source documents. */
public interface RagBenchmarkDocumentQueryPort {
  /** @param courseCohortId owning cohort
   * @return active documents in the cohort
   */
  List<RagDocument> findActiveByCourse(UUID courseCohortId);

  /** @param id document identifier
   * @return matching document when present
   */
  Optional<RagDocument> findById(UUID id);
}
