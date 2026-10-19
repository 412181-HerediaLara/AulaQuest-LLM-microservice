package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/** Queue operations used by the ingestion worker. */
public interface RagIngestionWorkerQueuePort {
  /** @return the next queued job, when available */
  Optional<RagIngestionJob> claimNextQueued();

  /** Renueva el lease de los trabajos que esta instancia sigue procesando.
   * @param ids trabajos RUNNING reclamados por esta instancia */
  void touchRunning(Collection<UUID> ids);

  /** Requeues a job after a transient failure.
   * @param id job identifier
   * @param attempts updated attempt count
   * @param nextAttemptAt retry time
   * @param reason stable failure code */
  void requeue(UUID id, int attempts, OffsetDateTime nextAttemptAt, String reason);
}
