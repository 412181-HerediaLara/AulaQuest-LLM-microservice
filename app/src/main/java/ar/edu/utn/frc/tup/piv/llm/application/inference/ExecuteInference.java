package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Detail;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ejecuta una operación aceptada o en espera. Antes de despachar vuelve a
 * mirar el curso (apagado cancela; Cursos caído deja en espera) y el
 * presupuesto; guarda DISPATCHED antes de llamar al modelo. Lo incierto queda
 * OUTCOME_UNKNOWN con la reserva tomada; lo terminado no se vuelve a correr.
 * Lo que el proveedor no pudo atender sin generar espera, hasta que vence la
 * ventana de reintento: entonces falla con PROVIDER_ERROR.
 */
public class ExecuteInference {
  /** Logger; nunca recibe pedidos ni mensajes del proveedor. */
  private static final Logger LOG = LoggerFactory.getLogger(ExecuteInference.class);

  /** Operaciones guardadas. */
  private final InferenceOperationRepository operations;
  /** Modo de IA del curso. */
  private final CourseAiModePort modes;
  /** Bolsa de presupuesto. */
  private final InferenceBudgetPort budget;
  /** Modelo del evaluador de prácticos. */
  private final InferenceModelPort model;
  /** Cierre con la respuesta del proveedor. */
  private final InferenceReplyHandler replies;
  /** Cuánto se espera al proveedor antes de fallar. */
  private final ProviderRetryWindow retryWindow;

  /** @param ports operaciones, modo del curso, presupuesto y modelo
   * @param mapper lector JSON */
  public ExecuteInference(InferencePorts ports, ObjectMapper mapper) {
    this(ports, mapper, ProviderRetryWindow.standard());
  }

  /** @param ports operaciones, modo del curso, presupuesto y modelo
   * @param mapper lector JSON
   * @param retryWindowParam plazo de espera al proveedor */
  public ExecuteInference(InferencePorts ports, ObjectMapper mapper, ProviderRetryWindow retryWindowParam) {
    this.retryWindow = retryWindowParam;
    this.operations = ports.operations();
    this.modes = ports.modes();
    this.budget = ports.budget();
    this.model = ports.model();
    this.replies = new InferenceReplyHandler(ports.budget(), mapper);
  }

  /** @param key operación
   * @return la operación como quedó, o vacío si no existe */
  public Optional<InferenceOperation> execute(InferenceKey key) {
    return operations.find(key).map(this::run);
  }

  private InferenceOperation run(InferenceOperation current) {
    if (current.status() != InferenceStatus.ACCEPTED && current.status() != InferenceStatus.WAITING) {
      return current;
    }
    CourseAiMode mode = modes.modeOf(current.key().courseCohortId());
    if (mode == CourseAiMode.NO_AI) {
      budget.release(current.key());
      return save(current, current.cancelled());
    }
    if (mode != CourseAiMode.AI_ENABLED) {
      return save(current, current.waiting(WaitReason.COURSE_MODE_UNAVAILABLE));
    }
    UUID course = current.key().courseCohortId();
    if (!model.available(course)) {
      return save(current, current.waiting(WaitReason.MODEL_UNAVAILABLE));
    }
    if (expiredRetry(current)) {
      return expireRetry(current);
    }
    if (!model.ready(course)) {
      var next = providerWait(current, "breaker abierto");
      if (next.status() == InferenceStatus.FAILED) {
        budget.release(current.key());
      }
      return save(current, next);
    }
    if (!budget.reserve(current.key(), current.payload().estimatedUsd())) {
      return save(current, current.waiting(WaitReason.BUDGET_EXHAUSTED));
    }
    var dispatched = current.dispatched();
    if (!operations.replace(current, dispatched)) {
      var actual = operations.find(current.key()).orElse(current);
      if (actual.status().terminal()) {
        // Otro intento (p. ej. una cancelación) ganó el CAS: no dejar la
        // reserva tomada.
        budget.release(current.key());
      }
      return actual;
    }
    return save(dispatched, dispatch(dispatched));
  }

  // Una espera sin modelo nunca despachó: no se confunde con un reintento.
  // Se consulta antes de reservar y de invocar, aunque el proveedor se recuperó.
  private boolean expiredRetry(InferenceOperation current) {
    return current.status() == InferenceStatus.WAITING
        && current.detail().waitReason() == WaitReason.MODEL_UNAVAILABLE
        && operations.timeline(current.key())
            .map(t -> t.dispatchedAt() != null && retryWindow.expired(t.createdAt())).orElse(false);
  }

  private InferenceOperation expireRetry(InferenceOperation current) {
    var next = providerWait(current, null);
    if (operations.replace(current, next)) {
      budget.release(current.key());
      return next;
    }
    return operations.find(current.key()).orElse(current);
  }

  private InferenceOperation dispatch(InferenceOperation dispatched) {
    try {
      var reply = model.invoke(dispatched.key(), dispatched.payload());
      return replies.close(dispatched, dispatched.payload().outputSchema(), reply);
    } catch (InferenceProviderUnavailableException e) {
      budget.release(dispatched.key());
      return e.reason() == WaitReason.MODEL_UNAVAILABLE ? providerWait(dispatched, e.summary())
          : dispatched.waiting(e.reason());
    } catch (InferenceRequestTooLargeException e) {
      budget.release(dispatched.key());
      return failed(dispatched, FailureReason.REQUEST_TOO_LARGE,
          e.summary() == null ? null : "El pedido supera el tamaño que admite el modelo: " + e.summary());
    } catch (InferenceProviderRejectedException e) {
      budget.release(dispatched.key());
      return failed(dispatched, e.summary() == null ? null : "El proveedor rechazó el pedido: " + e.summary());
    } catch (InferenceOutcomeUnknownException e) {
      return dispatched.outcomeUnknown();
    }
  }

  // Espera al proveedor hasta que venza la ventana; después falla. Se mide
  // desde la aceptación (created_at): la tabla no guarda cuándo empezó la
  // espera.
  private InferenceOperation providerWait(InferenceOperation current, String summary) {
    boolean expired = operations.timeline(current.key()).map(t -> retryWindow.expired(t.createdAt())).orElse(false);
    if (!expired) {
      return current.waiting(WaitReason.MODEL_UNAVAILABLE);
    }
    LOG.warn("Inferencia {} (curso-cohorte {}): el proveedor no respondió en {} min ({}); falla con PROVIDER_ERROR",
        current.key().inferenceId(), current.key().courseCohortId(), retryWindow.minutes(), summary);
    String reason = "El proveedor no respondió en " + retryWindow.minutes() + " min";
    return failed(current, summary == null ? reason : reason + ": " + summary);
  }

  private static InferenceOperation failed(InferenceOperation current, String failureDetail) {
    return failed(current, FailureReason.PROVIDER_ERROR, failureDetail);
  }

  private static InferenceOperation failed(InferenceOperation current, FailureReason reason, String failureDetail) {
    return current.failed(new Detail(null, reason, null, List.of(), null, failureDetail), InferenceCost.NONE);
  }

  private InferenceOperation save(InferenceOperation current, InferenceOperation next) {
    return operations.replace(current, next) ? next : operations.find(current.key()).orElse(current);
  }
}
