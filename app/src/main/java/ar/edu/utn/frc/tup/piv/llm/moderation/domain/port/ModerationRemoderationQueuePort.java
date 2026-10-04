package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import java.util.List;
import java.util.Optional;

/** Cola persistente de re-moderación (EP-08, H06-01/H06-02): Postgres con
 * reclamo atómico, así dos workers nunca toman el mismo trabajo. */
public interface ModerationRemoderationQueuePort {

  /** Encola un candidato pendiente (idempotente por message_id).
   * @param item trabajo a encolar */
  void enqueue(RemoderationWorkItem item);

  /** Reclama hasta {@code limit} trabajos PENDING listos para reintentar y
   * cuenta el intento (el trabajo devuelto ya trae {@code attempts} con él).
   * @param limit cantidad máxima de trabajos
   * @return los trabajos reclamados */
  List<RemoderationWorkItem> claimNext(int limit);

  /** Marca un trabajo DONE (re-moderado) y borra su texto; ignora los que ya no
   * están PENDING.
   * @param id id del trabajo */
  void markDone(long id);

  /** Marca un trabajo FAILED (agotó reintentos) y borra su texto; ignora los que
   * ya no están PENDING.
   * @param id id del trabajo */
  void markFailed(long id);

  /** Difiere el siguiente intento (backoff); solo sobre trabajos PENDING.
   * @param id id del trabajo
   * @param delayMillis espera antes del próximo intento, en ms */
  void scheduleRetry(long id, long delayMillis);

  /** Trabajos PENDING más viejos que el TTL y sin lease vigente (nadie los está
   * procesando), para darles un veredicto final y cerrarlos. No cambia su estado.
   * @param ttl antigüedad máxima de un trabajo pendiente
   * @param limit cantidad máxima de trabajos
   * @return los trabajos vencidos, del más viejo al más nuevo */
  List<RemoderationWorkItem> findExpired(java.time.Duration ttl, int limit);

  /** @return cantidad de trabajos PENDING (métrica de la cola) */
  long pendingCount();

  /** @param id id del trabajo
   * @return el trabajo, si existe */
  Optional<RemoderationWorkItem> findById(long id);
}
