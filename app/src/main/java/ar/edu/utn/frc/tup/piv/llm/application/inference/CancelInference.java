package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import java.util.Optional;

/** Cancela una operación no despachada (ACCEPTED o WAITING) o de resultado
 * incierto (OUTCOME_UNKNOWN: el llamador la regenera con otro id) y libera su
 * reserva; también consulta operaciones aunque el evaluador esté apagado. */
public class CancelInference {
  /** Operaciones guardadas. */
  private final InferenceOperationRepository operations;
  /** Bolsa de presupuesto. */
  private final InferenceBudgetPort budget;

  /** @param operationsParam operaciones guardadas
   * @param budgetParam bolsa de presupuesto */
  public CancelInference(InferenceOperationRepository operationsParam, InferenceBudgetPort budgetParam) {
    this.operations = operationsParam;
    this.budget = budgetParam;
  }

  /** @param key operación
   * @return la operación cancelada, o vacío si no existe
   * @throws IllegalStateException si ya se despachó y no es incierta */
  public Optional<InferenceOperation> cancel(InferenceKey key) {
    return operations.find(key).map(current -> {
      var cancelled = current.cancelled();
      if (!operations.replace(current, cancelled)) {
        return operations.find(key).orElse(current);
      }
      budget.release(key);
      return cancelled;
    });
  }

  /** @param key operación
   * @return la operación, si existe; nunca dispara una ejecución */
  public Optional<InferenceOperation> find(InferenceKey key) {
    return operations.find(key);
  }
}
