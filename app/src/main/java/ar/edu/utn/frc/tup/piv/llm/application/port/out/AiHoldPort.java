package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Trabajos de IA que la política de la organización retiene (fase 4a, ADR-032):
 * evaluaciones diferidas y prácticos en espera. Reúne lo que necesitan quien
 * retiene, quien despierta y quien vence. */
public interface AiHoldPort {
  /** Retiene una evaluación: queda diferida sin próxima fecha, con su causa.
   * @param attempt intento con su transcripción
   * @param cause causa de la retención
   * @param until hasta cuándo espera si no estaba ya retenida */
  void holdEvaluation(DeferredRetryAttempt attempt, String cause, Instant until);

  /** @param limit máximo de cursos
   * @return cursos con evaluaciones retenidas */
  List<UUID> heldEvaluationCohorts(int limit);

  /** @param course curso cuya retención terminó
   * @return evaluaciones devueltas a la cola de reintentos */
  int wakeEvaluations(UUID course);

  /** Vence las evaluaciones retenidas cuyo plazo pasó, a {@code RETRY_EXHAUSTED}.
   * @param limit máximo de filas
   * @return las filas vencidas */
  List<DeferredRetryEntry> expireEvaluations(int limit);

  /** @param limit máximo de cursos
   * @return cursos con prácticos retenidos */
  List<UUID> heldPracticalCohorts(int limit);

  /** Deja los prácticos retenidos de un curso listos para que su worker los
   * retome ahora, sin esperar el turno de su reintento.
   * @param course curso cuya retención pudo terminar
   * @return prácticos despertados */
  int wakePracticals(UUID course);
}
