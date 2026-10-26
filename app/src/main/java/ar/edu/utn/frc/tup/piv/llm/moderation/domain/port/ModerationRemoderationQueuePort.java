package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import java.util.List;
import java.util.Optional;

/** Cola persistente de re-moderación (EP-08, H06-01/H06-02): Postgres con
 * reclamo atómico, así dos workers nunca toman el mismo trabajo. */
public interface ModerationRemoderationQueuePort {

  /** Encola un candidato pendiente con prioridad 0 (idempotente por message_id).
   * @param item trabajo a encolar */
  default void enqueue(RemoderationWorkItem item) {
    enqueue(item, 0);
  }

  /** Encola un candidato pendiente (idempotente por message_id). Se reclama
   * primero la prioridad más alta; a igual prioridad, lo más viejo (y el id
   * menor si llegaron juntos).
   * @param item trabajo a encolar
   * @param priority 0 normal; 1 posible autolesión (MOD-H14) */
  void enqueue(RemoderationWorkItem item, int priority);

  /** Reclama hasta {@code limit} trabajos PENDING listos para reintentar.
   * @param limit cantidad máxima de trabajos
   * @return los trabajos reclamados */
  List<RemoderationWorkItem> claimNext(int limit);

  /** Locks and verifies ownership inside the terminal transaction.
   * @param item claimed item
   * @return true only for the current, unexpired owner */
  default boolean lockClaim(RemoderationWorkItem item) {
    return item.claim().token() == null;
  }

  /** Persist safe diagnosis without storing provider messages.
   * @param id claimed row
   * @param code bounded operational code */
  default void recordDiagnostic(long id, String code) {
    // Compatibility for historical in-memory implementations.
  }

  /** Marca un trabajo DONE (re-moderado) y borra su texto.
   * @param id id del trabajo */
  void markDone(long id);

  /** Marca un trabajo FAILED (agotó reintentos) y borra su texto.
   * @param id id del trabajo */
  void markFailed(long id);

  /** Difiere el siguiente intento (backoff); el reclamo ya contó el intento actual.
   * @param id id del trabajo
   * @param delayMillis espera antes del próximo intento, en ms */
  void scheduleRetry(long id, long delayMillis);

  /** Los PENDING más viejos que el TTL, sin tocarlos.
   * @param ttl antigüedad máxima de un trabajo pendiente
   * @return los message_id de los trabajos vencidos */
  List<String> findExpired(java.time.Duration ttl);

  /** Pasa a FAILED un PENDING más viejo que el TTL y borra su texto (E-7). Se
   * llama de a uno para que cada mensaje tenga su propia transacción.
   * @param messageId mensaje del trabajo a vencer
   * @param ttl antigüedad máxima de un trabajo pendiente
   * @return {@code true} si lo venció; {@code false} si ya no estaba PENDING */
  boolean expire(String messageId, java.time.Duration ttl);

  /** @return cantidad de trabajos PENDING (métrica de la cola) */
  long pendingCount();

  /** @param id id del trabajo
   * @return el trabajo, si existe */
  Optional<RemoderationWorkItem> findById(long id);
}
