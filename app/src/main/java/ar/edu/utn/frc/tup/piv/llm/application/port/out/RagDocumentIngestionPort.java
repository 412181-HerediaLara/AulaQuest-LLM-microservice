package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persists RAG documents and reads their original content. */
public interface RagDocumentIngestionPort {
  /** @param document document metadata to persist
   * @param pdfBytes original document bytes
   * @return persisted document
   */
  RagDocument save(RagDocument document, byte[] pdfBytes);

  /** @param id document identifier
   * @return document when present
   */
  Optional<RagDocument> findById(UUID id);

  /** @param courseCohortId owning cohort
   * @return documents belonging to the cohort
   */
  List<RagDocument> findAllByCourse(UUID courseCohortId);

  /** @param id document identifier
   * @return original document bytes, or {@code null} when absent
   */
  byte[] getPdfBytes(UUID id);

  /** @param id document to deactivate */
  void deactivate(UUID id);
}
