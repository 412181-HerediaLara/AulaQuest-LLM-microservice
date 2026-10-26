package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads and switches active RAG document versions. */
public interface RagVersionActivationPort {
  /** @param id document identifier
   * @return document when present */
  Optional<RagDocument> findById(UUID id);

  /** @param id document identifier
   * @return whether the document has been retired */
  boolean isRetired(UUID id);

  /** @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return active versions for the material */
  List<RagDocument> findActiveByContent(UUID courseCohortId, String contentId);

  /** @param courseCohortId owning cohort
   * @param documentId version to activate
   * @return activated document */
  RagDocument activate(UUID courseCohortId, UUID documentId);

  /** @param id document identifier */
  void retire(UUID id);
}
