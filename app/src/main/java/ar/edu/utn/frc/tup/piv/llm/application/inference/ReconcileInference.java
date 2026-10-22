package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;

/** Resuelve una operación OUTCOME_UNKNOWN (o un DISPATCHED vencido por
 * proceso caído) preguntándole al proveedor qué pasó. Nunca la vuelve a
 * enviar: si el proveedor no sabe, queda incierta y la reserva sigue tomada. */
public class ReconcileInference {
  /** Operaciones guardadas. */
  private final InferenceOperationRepository operations;
  /** Modelo, para consultar lo registrado. */
  private final InferenceModelPort model;
  /** Cierre con la respuesta del proveedor. */
  private final InferenceReplyHandler replies;

  /** @param operationsParam operaciones guardadas
   * @param modelParam modelo del evaluador de prácticos
   * @param budget bolsa de presupuesto
   * @param mapper lector JSON */
  public ReconcileInference(InferenceOperationRepository operationsParam, InferenceModelPort modelParam,
      InferenceBudgetPort budget, ObjectMapper mapper) {
    this.operations = operationsParam;
    this.model = modelParam;
    this.replies = new InferenceReplyHandler(budget, mapper);
  }

  /** @param key operación
   * @return la operación como quedó, o vacío si no existe */
  public Optional<InferenceOperation> reconcile(InferenceKey key) {
    return operations.find(key).map(this::resolve);
  }

  private InferenceOperation resolve(InferenceOperation read) {
    var current = read;
    if (current.status() == InferenceStatus.DISPATCHED) {
      var unknown = current.outcomeUnknown();
      if (!operations.replace(current, unknown)) {
        return operations.find(current.key()).orElse(current);
      }
      current = unknown;
    }
    if (current.status() != InferenceStatus.OUTCOME_UNKNOWN) {
      return current;
    }
    var reply = model.lookup(current.key());
    if (reply.isEmpty()) {
      return current;
    }
    var closed = replies.close(current, current.payload().outputSchema(), reply.get());
    return operations.replace(current, closed) ? closed : operations.find(current.key()).orElse(current);
  }
}
