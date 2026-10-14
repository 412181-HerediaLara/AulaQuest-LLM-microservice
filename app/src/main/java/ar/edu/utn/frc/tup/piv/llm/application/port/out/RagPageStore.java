package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import java.util.List;
import java.util.UUID;

/** Stores classified pages associated with an ingested document. */
public interface RagPageStore {
  /** Replaces the stored classification for a document.
   * @param documentId document whose pages are replaced
   * @param pages classified pages in document order */
  void replaceAll(UUID documentId, List<RagPage> pages);
}
