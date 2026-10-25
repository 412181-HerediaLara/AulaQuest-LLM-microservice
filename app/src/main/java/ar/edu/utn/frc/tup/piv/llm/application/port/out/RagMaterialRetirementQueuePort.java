package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Cancels open ingestion jobs when material is retired. */
public interface RagMaterialRetirementQueuePort {
  /** Persists retirement evidence even when no ingestion job exists.
   * @param cohort owning cohort
   * @param material material identifier
   * @param version version declared by the producer */
  void recordRetirement(UUID cohort, String material, int version);

  /** @param courseCohortId owning cohort
   * @param contentId material identifier
   * @return canceled jobs
   */
  int cancelOpenFor(UUID courseCohortId, String contentId);

  /** @param courseCohortId owning cohort
   * @return canceled jobs
   */
  int cancelOpenForCourse(UUID courseCohortId);
}
