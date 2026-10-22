package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Payload;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceTimeline;
import java.util.Optional;

/** Lo que pide el endpoint de inferencia: aceptar (con el costo estimado del
 * modelo del curso), consultar sin ejecutar y cancelar de forma idempotente.
 * Repetir un pedido en espera adelanta su próximo intento. */
public class PracticalInferenceService {
  /** Aceptación de pedidos. */
  private final AcceptInference accept;
  /** Cancelación y consulta. */
  private final CancelInference cancellation;
  /** Operaciones guardadas, para las fechas y el turno. */
  private final InferenceOperationRepository operations;
  /** Modelo, para estimar el costo a reservar. */
  private final InferenceModelPort model;

  /** @param acceptParam aceptación
   * @param cancelParam cancelación y consulta
   * @param operationsParam operaciones guardadas
   * @param modelParam modelo del evaluador de prácticos */
  public PracticalInferenceService(AcceptInference acceptParam, CancelInference cancelParam,
      InferenceOperationRepository operationsParam, InferenceModelPort modelParam) {
    this.accept = acceptParam;
    this.cancellation = cancelParam;
    this.operations = operationsParam;
    this.model = modelParam;
  }

  /** @param key identidad
   * @param requestHash hash del cuerpo
   * @param evaluatorEnabled flag del llamador
   * @param request pedido; su costo estimado se reemplaza por el del modelo
   * @return la operación, si es nueva, y sus fechas */
  public Submitted submit(InferenceKey key, String requestHash, Boolean evaluatorEnabled, Payload request) {
    var estimate = model.estimateUsd(key.courseCohortId(), request.messages(), request.maxOutputTokens());
    var payload = new Payload(request.messages(), request.outputSchema(), request.maxOutputTokens(),
        request.timeoutMs(), estimate, request.externalReference());
    var accepted = accept.accept(new AcceptInference.Command(key, requestHash, evaluatorEnabled, payload));
    if (!accepted.created() && accepted.operation().status() == InferenceStatus.WAITING) {
      operations.wake(key);
    }
    return new Submitted(view(accepted.operation()), accepted.created());
  }

  /** @param key identidad
   * @return la operación y sus fechas; nunca ejecuta nada */
  public Optional<View> find(InferenceKey key) {
    return cancellation.find(key).map(this::view);
  }

  /** @param key identidad
   * @return la operación cancelada (o que ya lo estaba)
   * @throws ar.edu.utn.frc.tup.piv.llm.domain.inference.InvalidInferenceTransition
   *     si ya se despachó o terminó de otro modo */
  public Optional<View> cancel(InferenceKey key) {
    var current = cancellation.find(key);
    if (current.isPresent() && current.get().status() == InferenceStatus.CANCELLED) {
      return current.map(this::view);
    }
    return cancellation.cancel(key).map(this::view);
  }

  private View view(InferenceOperation operation) {
    var timeline = operations.timeline(operation.key()).orElse(new InferenceTimeline(null, null, null, null));
    return new View(operation, timeline);
  }

  /** @param operation operación
   * @param timeline sus fechas */
  public record View(InferenceOperation operation, InferenceTimeline timeline) { }

  /** @param view la operación y sus fechas
   * @param created si se creó ahora (202) o es una repetición (200) */
  public record Submitted(View view, boolean created) { }
}
