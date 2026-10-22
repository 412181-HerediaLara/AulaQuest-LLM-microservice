package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Queue operations used by the ingestion worker. */
public interface RagIngestionWorkerQueuePort {
  /** Ventana por defecto de la copia de staging, en horas
   * ({@code llm.rag.staging.max-age-hours}). Después de esa ventana la URL
   * prefirmada y la copia vencieron: reanudar solo gasta reintentos. */
  int DEFAULT_MAX_AGE_HOURS = 24;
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

  /** Marca un trabajo RUNNING como diferido por ausencia de IA en la cohorte.
   * Conserva la {@code url} (no la purga, a diferencia de {@code markFailed}).
   * Establece {@code no_ai_result_reported=true}.
   * @param id identificador del trabajo
   * @return {@code true} si el trabajo estaba RUNNING y se marcó DEFERRED_NO_AI */
  boolean deferNoAi(UUID id);

  /** Cohortes con trabajos {@code DEFERRED_NO_AI}, por páginas en orden de id,
   * dentro de la ventana por defecto.
   * @param afterParam última cohorte revisada; {@code null} empieza
   * @param limitParam tamaño de la página
   * @return cohortes posteriores a {@code afterParam} */
  default List<UUID> findCohortsWithDeferredAfter(UUID afterParam, int limitParam) {
    return findCohortsWithDeferredAfter(afterParam, limitParam, DEFAULT_MAX_AGE_HOURS);
  }

  /** Cohortes con trabajos {@code DEFERRED_NO_AI} recientes, por id.
   * @param afterParam última cohorte revisada; {@code null} empieza
   * @param limitParam tamaño de la página
   * @param maxAgeHours ventana de staging: solo trabajos actualizados dentro
   *     de esas horas
   * @return cohortes posteriores con al menos un trabajo en la ventana */
  List<UUID> findCohortsWithDeferredAfter(UUID afterParam, int limitParam, int maxAgeHours);

  /** Reanuda los trabajos {@code DEFERRED_NO_AI} recientes de una cohorte,
   * pasándolos a {@code QUEUED} con {@code attempts=0} y
   * {@code next_attempt_at=now()}.
   * @param cohortId cohorte cuyos trabajos se reanudan
   * @return cantidad de trabajos reanudados */
  default int resumeDeferred(UUID cohortId) {
    return resumeDeferred(cohortId, DEFAULT_MAX_AGE_HOURS);
  }

  /** Reanuda solo los trabajos {@code DEFERRED_NO_AI} que todavía podrían tener
   * copia en staging; los más viejos quedan diferidos.
   * @param cohortId cohorte cuyos trabajos se reanudan
   * @param maxAgeHours ventana de staging en horas
   * @return cantidad de trabajos reanudados */
  int resumeDeferred(UUID cohortId, int maxAgeHours);

  /** Indica si el trabajo tiene la marca {@code no_ai_result_reported=true},
   * es decir, que ya se publicó {@code MATERIAL_INDEXED} con
   * {@code chunk_count=0} al diferirlo.
   * @param id identificador del trabajo
   * @return {@code true} si la marca está activa; {@code false} si no existe
   *     o si la columna vale {@code false} */
  boolean isNoAiResultReported(UUID id);
}
