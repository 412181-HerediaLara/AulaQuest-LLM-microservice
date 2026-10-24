package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Reads ingestion job state while material indexing is in progress. */
public interface RagMaterialIndexerQueuePort extends RagIngestionClaimPort {
  /** @param jobId ingestion job identifier
   * @return whether the job is still running */
  boolean isRunning(UUID jobId);
}
