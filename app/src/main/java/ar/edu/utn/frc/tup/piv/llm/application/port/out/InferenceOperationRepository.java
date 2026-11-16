package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCorrelation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceTimeline;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Operaciones de inferencia guardadas. */
public interface InferenceOperationRepository {

  /** @param key identidad
   * @return la operación, si existe */
  Optional<InferenceOperation> find(InferenceKey key);

  /** @param key identidad
   * @return las fechas de la operación, si existe */
  Optional<InferenceTimeline> timeline(InferenceKey key);

  /** Anota que la operación empezó a esperar al proveedor; no pisa la primera.
   * @param key identidad */
  default void markProviderWait(InferenceKey key) {
    // Sin registro de la espera: la ventana solo se puede medir desde la aceptación.
  }

  /** @param key identidad
   * @return cuándo empezó a esperar al proveedor, si alguna vez esperó */
  default Optional<java.time.Instant> providerWaitStartedAt(InferenceKey key) {
    return Optional.empty();
  }

  /** @param key identidad
   * @return la correlación guardada, si la operación existe */
  Optional<InferenceCorrelation> correlation(InferenceKey key);

  /** @param operation operación nueva
   * @return si se guardó (false si ya había una con esa identidad) */
  boolean insert(InferenceOperation operation);

  /** Reemplaza solo si la guardada sigue en el estado de {@code current}.
   * @param current operación leída
   * @param next operación nueva
   * @return si se reemplazó */
  boolean replace(InferenceOperation current, InferenceOperation next);

  /** Toma operaciones ACCEPTED o WAITING cuyo turno llegó, con
   * {@code FOR UPDATE SKIP LOCKED}, y les fija un turno nuevo.
   * @param limit máximo a tomar
   * @param backoff espera hasta el próximo turno de cada una
   * @return las operaciones tomadas */
  List<InferenceKey> claimRunnable(int limit, Duration backoff);

  /** Toma operaciones OUTCOME_UNKNOWN, o DISPATCHED cuyo plazo venció, para
   * reconciliarlas; nunca para reenviarlas.
   * @param limit máximo a tomar
   * @param backoff espera hasta el próximo turno de cada una
   * @return las operaciones tomadas */
  List<InferenceKey> claimUnresolved(int limit, Duration backoff);

  /** Toma operaciones en WAITING cuya retención de política
   * ({@code ai_hold_until}) venció, con {@code FOR UPDATE SKIP LOCKED}, para
   * pasarlas a FAILED; las más vencidas primero.
   * @param limit máximo a tomar
   * @param backoff espera hasta que otro worker las vuelva a tomar
   * @return las operaciones tomadas */
  List<InferenceKey> claimExpiredHolds(int limit, Duration backoff);

  /** Adelanta el turno de una operación en espera (el llamador reintentó).
   * @param key identidad */
  void wake(InferenceKey key);

  /** Borra la salida de las operaciones cuya retención venció y las marcas de
   * idempotencia de más de un año.
   * @param now momento de la purga
   * @return cuántas salidas se borraron */
  int purge(Instant now);
}
