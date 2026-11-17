package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCost;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Detail;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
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
// Si la política retiene la función, la operación espera con el motivo y su
// ai_hold_until (que no se prorroga) y no reserva presupuesto. Con la key del
// docente sirviendo tampoco reserva el presupuesto de la organización. Si al
// ejecutar no queda presupuesto (tope del curso o tope diario), la operación
// falla con BUDGET_EXHAUSTED: nunca espera sin plazo.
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
  /** Pausa de toda la fila mientras el proveedor limita el uso. */
  private final ProviderRateLimitPause pause;

  /** @param ports operaciones, modo del curso, presupuesto y modelo
   * @param mapper lector JSON */
  public ExecuteInference(InferencePorts ports, ObjectMapper mapper) {
    this(ports, mapper, ProviderRetryWindow.standard());
  }

  /** @param ports operaciones, modo del curso, presupuesto y modelo
   * @param mapper lector JSON
   * @param retryWindowParam plazo de espera al proveedor */
  public ExecuteInference(InferencePorts ports, ObjectMapper mapper, ProviderRetryWindow retryWindowParam) {
    this(ports, mapper, retryWindowParam, ProviderRateLimitPause.off());
  }

  /** @param ports operaciones, modo del curso, presupuesto y modelo
   * @param mapper lector JSON
   * @param retryWindowParam plazo de espera al proveedor
   * @param pauseParam pausa del despacho ante un límite de uso (429) */
  public ExecuteInference(InferencePorts ports, ObjectMapper mapper, ProviderRetryWindow retryWindowParam,
      ProviderRateLimitPause pauseParam) {
    this.pause = pauseParam;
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
    var blocked = courseBlock(current);
    if (blocked.isPresent()) {
      return blocked.get();
    }
    UUID course = current.key().courseCohortId();
    var route = model.route(course);
    if (route.held()) {
      return hold(current, route);
    }
    if (lacksModel(route, course)) {
      return save(current, current.waiting(WaitReason.MODEL_UNAVAILABLE));
    }
    if (expiredRetry(current)) {
      return expireRetry(current);
    }
    var held = providerBusy(current, course);
    if (held.isPresent()) {
      return held.get();
    }
    if (!route.personal() && !budget.reserve(current.key(), current.payload().estimatedUsd())) {
      // The practical grader never waits without a deadline for budget: the
      // caller gets the failure and decides (the provisional grade), instead
      // of the operation sitting in WAITING.
      return save(current, budgetExhausted(current));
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
    return save(dispatched, dispatch(dispatched, route.personal()));
  }

  // Sin llamar al proveedor: pausado por un 429 (la ventana de reintento sigue
  // corriendo, a lo sumo el máximo de la pausa) o con el breaker abierto.
  private Optional<InferenceOperation> providerBusy(InferenceOperation current, UUID course) {
    if (pause.active()) {
      return Optional.of(save(current, current.waiting(WaitReason.MODEL_UNAVAILABLE)));
    }
    if (model.ready(course)) {
      return Optional.empty();
    }
    var next = providerWait(current, "breaker abierto");
    if (next.status() == InferenceStatus.FAILED) {
      budget.release(current.key());
    }
    return Optional.of(save(current, next));
  }

  // La key del docente no necesita el modelo de la organización.
  private boolean lacksModel(InferenceModelPort.Route route, UUID course) {
    return !route.personal() && !model.available(course);
  }

  private Optional<InferenceOperation> courseBlock(InferenceOperation current) {
    CourseAiMode mode = modes.modeOf(current.key().courseCohortId());
    if (mode == CourseAiMode.NO_AI) {
      budget.release(current.key());
      return Optional.of(save(current, current.cancelled()));
    }
    if (mode != CourseAiMode.AI_ENABLED) {
      return Optional.of(save(current, current.waiting(WaitReason.COURSE_MODE_UNAVAILABLE)));
    }
    return Optional.empty();
  }

  // La política retiene: no hay nada reservado que conservar. El plazo se fija
  // la primera vez y no se prorroga en cada pasada.
  private InferenceOperation hold(InferenceOperation current, InferenceModelPort.Route route) {
    budget.release(current.key());
    Instant until = current.detail().aiHoldUntil();
    if (until == null) {
      until = retryWindow.clock().instant().plus(route.holdFor());
    }
    return save(current, current.waiting(route.reason(), until));
  }

  // Una espera sin modelo nunca despachó: no se confunde con un reintento.
  // Se consulta antes de reservar y de invocar, aunque el proveedor se recuperó.
  private boolean expiredRetry(InferenceOperation current) {
    return current.status() == InferenceStatus.WAITING
        && current.detail().waitReason() == WaitReason.MODEL_UNAVAILABLE
        && operations.timeline(current.key())
            .map(t -> t.dispatchedAt() != null).orElse(false)
        && windowExpired(current.key());
  }

  private InferenceOperation expireRetry(InferenceOperation current) {
    var next = providerWait(current, null);
    if (operations.replace(current, next)) {
      budget.release(current.key());
      return next;
    }
    return operations.find(current.key()).orElse(current);
  }

  private InferenceOperation dispatch(InferenceOperation dispatched, boolean personalRoute) {
    try {
      var callStartedAt = pause.now();
      var reply = model.invoke(dispatched.key(), dispatched.payload());
      pause.recovered(callStartedAt);
      if (personalRoute) {
        chargeFallbackToTheCourse(dispatched.key(), reply);
      }
      return replies.close(dispatched, dispatched.payload().outputSchema(), reply);
    } catch (InferenceProviderUnavailableException e) {
      budget.release(dispatched.key());
      if (e.reason() == WaitReason.BUDGET_EXHAUSTED) {
        return budgetExhausted(dispatched);
      }
      pauseIfRateLimited(e);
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
    } catch (FunctionUnavailableException e) {
      // Nothing was sent: no key can grade now. It must not stay DISPATCHED,
      // which would end as OUTCOME_UNKNOWN.
      budget.release(dispatched.key());
      return dispatched.failed(new Detail(null, FailureReason.AI_UNAVAILABLE, null, List.of(), null,
          e.getMessage()), InferenceCost.NONE);
    }
  }

  // Una ruta personal no reserva nada. Si la key del docente falló y corrigió la
  // organización, ese gasto es de la organización: se anota en el curso, sin
  // reservar y sin que un fallo al anotarlo cambie el resultado de la corrección.
  private void chargeFallbackToTheCourse(InferenceKey key, InferenceModelPort.Reply reply) {
    var credential = reply.run() == null ? null : reply.run().credential();
    if (credential == null || credential.scope() != ModelRun.Scope.ORGANIZATION || reply.costUsd() == null) {
      return;
    }
    try {
      budget.record(key, reply.costUsd());
    } catch (RuntimeException e) {
      LOG.warn("Inferencia {} (curso-cohorte {}): no se pudo anotar el gasto de la organización en el curso",
          key.inferenceId(), key.courseCohortId(), e);
    }
  }

  // Desde el primer fallo, una operación que hizo fila sin fallar no llega a
  // su primer error con la ventana gastada; sin fallo anotado, no venció.
  private boolean windowExpired(InferenceKey key) {
    if (retryWindow.fromFirstFailure()) {
      return operations.providerWaitStartedAt(key).map(retryWindow::expired).orElse(false);
    }
    return operations.timeline(key).map(t -> retryWindow.expired(t.createdAt())).orElse(false);
  }

  private void pauseIfRateLimited(InferenceProviderUnavailableException failure) {
    if (!failure.rateLimited()) {
      return;
    }
    var wait = pause.limited();
    if (!wait.isZero()) {
      LOG.warn("El proveedor limitó el uso ({}): el despacho de inferencias se pausa {} s",
          failure.summary(), wait.toSeconds());
    }
  }

  // Espera al proveedor hasta que venza la ventana; después falla. Anota el
  // comienzo de la espera para poder medir la ventana desde el primer fallo.
  private InferenceOperation providerWait(InferenceOperation current, String summary) {
    if (!windowExpired(current.key())) {
      if (retryWindow.fromFirstFailure()) {
        operations.markProviderWait(current.key());
      }
      return current.waiting(WaitReason.MODEL_UNAVAILABLE);
    }
    LOG.warn("Inferencia {} (curso-cohorte {}): el proveedor no respondió en {} min ({}); falla con PROVIDER_ERROR",
        current.key().inferenceId(), current.key().courseCohortId(), retryWindow.minutes(), summary);
    String reason = "El proveedor no respondió en " + retryWindow.minutes() + " min";
    return failed(current, summary == null ? reason : reason + ": " + summary);
  }

  private static InferenceOperation budgetExhausted(InferenceOperation current) {
    return failed(current, FailureReason.BUDGET_EXHAUSTED, FailureReason.BUDGET_EXHAUSTED.detail());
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
