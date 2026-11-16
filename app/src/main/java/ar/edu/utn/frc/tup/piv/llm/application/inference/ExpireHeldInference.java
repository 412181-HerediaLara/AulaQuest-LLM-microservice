package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import java.time.Clock;

/** Vence la retención de política de una operación en espera: si
 * {@code ai_hold_until} pasó, la operación falla con
 * {@code AI_UNAVAILABLE_MANUAL}, sin gasto, y suelta cualquier reserva. Vuelve
 * a mirar la fila antes de cerrarla: si otro intento la avanzó, no la toca. */
public class ExpireHeldInference {
  /** Operaciones guardadas. */
  private final InferenceOperationRepository operations;
  /** Bolsa de presupuesto. */
  private final InferenceBudgetPort budget;
  /** Reloj contra el que vence la retención. */
  private final Clock clock;

  /** @param operationsParam operaciones guardadas
   * @param budgetParam bolsa de presupuesto
   * @param clockParam reloj */
  public ExpireHeldInference(InferenceOperationRepository operationsParam, InferenceBudgetPort budgetParam,
      Clock clockParam) {
    this.operations = operationsParam;
    this.budget = budgetParam;
    this.clock = clockParam;
  }

  /** @param key operación tomada para vencer
   * @return si pasó a FAILED en esta llamada */
  public boolean expire(InferenceKey key) {
    var now = clock.instant();
    return operations.find(key)
        .filter(current -> current.status() == InferenceStatus.WAITING)
        .filter(current -> current.detail().aiHoldUntil() != null && !current.detail().aiHoldUntil().isAfter(now))
        .map(current -> {
          boolean failed = operations.replace(current, current.holdExpired());
          if (failed) {
            budget.release(key);
          }
          return failed;
        }).orElse(false);
  }
}
