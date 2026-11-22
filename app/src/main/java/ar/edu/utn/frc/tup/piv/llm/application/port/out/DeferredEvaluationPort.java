package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence of the deferred evaluation queue. */
public interface DeferredEvaluationPort {
  /** @param attemptId intento a buscar
   * @return cuándo se difirió por primera vez, que es poco después de que el
   *     intento cerró; vacío si nunca se difirió o el puerto no lo sabe */
  default Optional<Instant> deferredSince(UUID attemptId) {
    return Optional.empty();
  }

  /** Enqueues an attempt that could not be evaluated.
   * @param attempt deferred attempt data
   * @param reason deferred reason code
   * @param nextRetryAt earliest moment to retry
   */
  void enqueue(DeferredRetryAttempt attempt, String reason, Instant nextRetryAt);

  /** Parks an attempt waiting on something external, such as the course budget:
   * it stays deferred without a next retry date, so no claim picks it up.
   * @param attempt deferred attempt data
   * @param reason deferred reason code
   */
  void park(DeferredRetryAttempt attempt, String reason);

  /** @param reason reason the attempts are parked with
   * @param limit maximum courses to return
   * @return courses with attempts parked for that reason
   */
  List<UUID> parkedCohorts(String reason, int limit);

  /** Pages the parked courses in id order, so a sweep reaches all of them.
   * @param reason reason the attempts are parked with
   * @param after last course of the previous page, or null to start over
   * @param limit maximum courses to return
   * @return courses after {@code after}, in id order
   */
  List<UUID> parkedCohortsAfter(String reason, UUID after, int limit);

  /** Returns a course's parked attempts to the retry queue, due now.
   * @param courseCohortId course whose wait ended
   * @param reason reason the attempts were parked with
   * @return attempts woken up
   */
  int wakeParked(UUID courseCohortId, String reason);

  /** Closes a course's parked attempts without evaluating them, purging their
   * transcripts.
   * @param courseCohortId course confirmed without AI
   * @param reason reason the attempts were parked with
   * @return ids of the attempts closed, for the audit log
   */
  List<UUID> completeParked(UUID courseCohortId, String reason);

  /** Marks the attempt row as completed.
   * @param attemptId attempt whose row closes
   * @return incident id carried by the closed row, if any
   */
  Optional<UUID> markCompleted(UUID attemptId);

  /** Counts open deferred rows of an incident.
   * @param incidentId incident to inspect
   * @return number of still open rows
   */
  int countOpenByIncident(UUID incidentId);

  /** Página de intentos estacionados por un motivo, en orden de id.
   * @param reason motivo con el que esperan
   * @param after último intento de la página anterior, o nulo para empezar
   * @param limit máximo de intentos
   * @return intentos posteriores a {@code after} */
  default List<ParkedAttempt> parkedAttemptsAfter(String reason, UUID after, int limit) {
    return List.of();
  }

  /** Devuelve a la cola un intento estacionado: queda vencido ahora y el claim
   * lo toma por orden de llegada.
   * @param attemptId intento estacionado
   * @param reason motivo con el que esperaba
   * @return si estaba estacionado y se despertó */
  default boolean wakeParkedAttempt(UUID attemptId, String reason) {
    return false;
  }
}
