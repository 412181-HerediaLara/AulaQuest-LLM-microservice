package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Queue operations used by the ingestion worker. */
public interface RagIngestionWorkerQueuePort {
  /** @return the next queued job, when available */
  Optional<RagIngestionJob> claimNextQueued();

  /** Requeues a job after a transient failure.
   * @param id job identifier
   * @param attempts updated attempt count
   * @param nextAttemptAt retry time
   * @param reason stable failure code */
  void requeue(UUID id, int attempts, OffsetDateTime nextAttemptAt, String reason);

  /** Marca un trabajo RUNNING como diferido por ausencia de IA en la cohorte.
   * Conserva la {@code url} (no la purga, a diferencia de {@code markFailed}).
   * Establece {@code no_ai_result_reported=true}.
   * @param id identificador del trabajo
   * @return {@code true} si el trabajo estaba RUNNING y se marcó DEFERRED_NO_AI */
  boolean deferNoAi(UUID id);

  /** Lista los identificadores de cohortes que tienen al menos un trabajo en
   * estado {@code DEFERRED_NO_AI}. No bloquea filas: la reanudación por cohorte
   * es un único {@code UPDATE} condicionado al estado, así que dos workers
   * concurrentes no reanudan dos veces el mismo trabajo.
   * @param limitParam cantidad máxima de cohortes a devolver
   * @return cohortes con trabajos diferidos */
  List<UUID> findCohortsWithDeferred(int limitParam);

  /** Reanuda todos los trabajos {@code DEFERRED_NO_AI} de una cohorte,
   * pasándolos a {@code QUEUED} con {@code attempts=0} y
   * {@code next_attempt_at=now()}.
   * @param cohortId cohorte cuyos trabajos se reanudan
   * @return cantidad de trabajos reanudados */
  int resumeDeferred(UUID cohortId);

  /** Indica si el trabajo tiene la marca {@code no_ai_result_reported=true},
   * es decir, que ya se publicó {@code MATERIAL_INDEXED} con
   * {@code chunk_count=0} al diferirlo.
   * @param id identificador del trabajo
   * @return {@code true} si la marca está activa; {@code false} si no existe
   *     o si la columna vale {@code false} */
  boolean isNoAiResultReported(UUID id);
}
