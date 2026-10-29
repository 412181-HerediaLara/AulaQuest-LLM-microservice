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

/**
 * Ejecuta una operación aceptada o en espera. Antes de despachar vuelve a
 * mirar el curso (apagado cancela; Cursos caído deja en espera) y el
 * presupuesto; guarda DISPATCHED antes de llamar al modelo. Lo incierto queda
 * OUTCOME_UNKNOWN con la reserva tomada; lo terminado no se vuelve a correr.
 * Lo que el proveedor no pudo atender sin generar vuelve a esperar.
 */
public class ExecuteInference {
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

  /** @param ports operaciones, modo del curso, presupuesto y modelo
   * @param mapper lector JSON */
  public ExecuteInference(InferencePorts ports, ObjectMapper mapper) {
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
    if (!model.available(course) || !model.ready(course)) {
      return save(current, current.waiting(WaitReason.MODEL_UNAVAILABLE));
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

  private InferenceOperation dispatch(InferenceOperation dispatched) {
    try {
      var reply = model.invoke(dispatched.key(), dispatched.payload());
      return replies.close(dispatched, dispatched.payload().outputSchema(), reply);
    } catch (InferenceProviderUnavailableException e) {
      budget.release(dispatched.key());
      return dispatched.waiting(e.reason());
    } catch (InferenceProviderRejectedException e) {
      budget.release(dispatched.key());
      return dispatched.failed(new Detail(null, FailureReason.PROVIDER_ERROR, null, List.of()), InferenceCost.NONE);
    } catch (InferenceOutcomeUnknownException e) {
      return dispatched.outcomeUnknown();
    }
  }

  private InferenceOperation save(InferenceOperation current, InferenceOperation next) {
    return operations.replace(current, next) ? next : operations.find(current.key()).orElse(current);
  }
}
