package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersion;
import java.util.List;
import java.util.UUID;

/** Reads indexed and pending versions for a material. */
public interface RagMaterialVersionQueryPort {
  /** @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return material versions, newest first
   */
  List<MaterialVersion> findVersions(UUID courseCohortId, String contentId);
}
