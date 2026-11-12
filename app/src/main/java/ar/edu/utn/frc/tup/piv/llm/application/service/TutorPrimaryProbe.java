package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayTargetRevision;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingAuditTrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Prueba aparte del principal del tutor. Cuando el breaker de un proveedor
 * vuelve a dejar pasar un pedido (HALF_OPEN), la pregunta del alumno no se usa
 * para probarlo: la responde el siguiente candidato y, en paralelo, un pedido
 * corto comprueba el principal con el mismo plazo que tendría al atender. Si
 * responde a tiempo el breaker se cierra y se vuelve a usar; si no, queda
 * abierto y se prueba de nuevo cuando termine la espera. */
final class TutorPrimaryProbe {
  /** Instrucciones del pedido de prueba: corto y sin datos del alumno. */
  static final String SYSTEM_PROMPT = "Es un chequeo de disponibilidad. Respondé solo: ok";
  /** Mensaje del pedido de prueba. */
  static final String USER_PROMPT = "¿Estás disponible?";
  /** De plataforma: la prueba no se le cobra al alumno ni al curso. */
  static final AiCallAttribution ATTRIBUTION = new AiCallAttribution(AiCallDomain.PLATFORM, null, null);
  /** Resultado de cada prueba, sin prompts ni respuestas. */
  private static final Logger LOG = LoggerFactory.getLogger(TutorPrimaryProbe.class);

  /** Estado de los breakers por proveedor. */
  private final GatewayExecutor executor;
  /** Key con la que se llama a cada deployment, para hallar su breaker. */
  private final Function<ModelDeploymentSummary, UUID> credentialOf;
  /** Dónde corre la prueba, fuera del pedido del alumno. */
  private final Executor runner;
  /** Proveedores con una prueba en curso: una sola a la vez por proveedor. */
  private final Set<String> running = ConcurrentHashMap.newKeySet();
  /** Revisión de cada key, la misma que suma la llamada real a su breaker. */
  private volatile GatewayTargetRevision revisions;

  /** @param executorParam AI Gateway, para leer el estado de los breakers
   * @param credentialParam key con la que se llama a cada deployment */
  TutorPrimaryProbe(GatewayExecutor executorParam,
      Function<ModelDeploymentSummary, UUID> credentialParam) {
    this(executorParam, credentialParam,
        command -> Thread.ofVirtual().name("tutor-probe").start(command));
  }

  /** @param executorParam AI Gateway, para leer el estado de los breakers
   * @param credentialParam key con la que se llama a cada deployment
   * @param runnerParam dónde corre la prueba */
  TutorPrimaryProbe(GatewayExecutor executorParam,
      Function<ModelDeploymentSummary, UUID> credentialParam, Executor runnerParam) {
    this.executor = Objects.requireNonNull(executorParam, "executor");
    this.credentialOf = Objects.requireNonNull(credentialParam, "credentialOf");
    this.runner = Objects.requireNonNull(runnerParam, "runner");
  }

  /** Uno con el mismo breaker no sirve: la prueba usa su único permiso.
   * @param function función TUTOR cuya cadena se recorre
   * @param candidates cadena TUTOR, en orden
   * @param index posición del candidato que se va a intentar
   * @param eligible si un candidato puede atender ahora
   * @return si el candidato vuelve tras fallar y otro posterior puede responder */
  boolean replaces(ModelFunction function, List<ModelCandidate> candidates, int index,
      Predicate<ModelCandidate> eligible) {
    String key = breakerKey(function, candidates.get(index));
    return recovering(key)
        && anotherAfter(candidates, index, eligible.and(next -> !key.equals(breakerKey(function, next))));
  }

  /** @param candidates cadena TUTOR, en orden
   * @param index posición del candidato actual
   * @param eligible si un candidato puede atender ahora
   * @return si después del actual queda otro que puede atender */
  static boolean anotherAfter(List<ModelCandidate> candidates, int index,
      Predicate<ModelCandidate> eligible) {
    return candidates.subList(index + 1, candidates.size()).stream().anyMatch(eligible);
  }

  /** @param eligible si un candidato puede atender ahora
   * @return el mismo criterio, leído una sola vez por candidato en el turno */
  static Predicate<ModelCandidate> oncePerTurn(Predicate<ModelCandidate> eligible) {
    Map<ModelCandidate, Boolean> seen = new HashMap<>();
    return candidate -> seen.computeIfAbsent(candidate, eligible::test);
  }

  /** El pedido de prueba al candidato. */
  @FunctionalInterface
  interface Call {
    /** @param prompts instrucciones y mensaje de la prueba, en ese orden
     * @param operation plazo de la prueba
     * @param observation dónde queda la falla que vio el AI Gateway */
    void invoke(String[] prompts, TutorOperation operation,
        AtomicReference<GatewayExecutor.FailureObservation> observation);
  }

  /** @param function función del perfil TUTOR que se prueba
   * @param observability dónde queda el recorrido de la prueba
   * @param timeout plazo del turno que disparó la prueba
   * @param call el pedido de prueba */
  record Check(ModelFunction function, RoutingObservability observability, Duration timeout, Call call) {
    /** Prueba del Tutor.
     * @param observabilityParam dónde queda el recorrido de la prueba
     * @param timeoutParam plazo del turno que disparó la prueba
     * @param callParam el pedido de prueba */
    Check(RoutingObservability observabilityParam, Duration timeoutParam, Call callParam) {
      this(ModelFunction.TUTOR, observabilityParam, timeoutParam, callParam);
    }
  }

  /** @param candidate candidato que vuelve después de fallar
   * @param check el pedido de prueba y dónde registrarlo */
  void start(ModelCandidate candidate, Check check) {
    start(breakerKey(check.function(), candidate), candidate.deployment().modelId(),
        () -> run(candidate, check));
  }

  // La prueba no comparte el plazo con un candidato de reserva.
  private void run(ModelCandidate candidate, Check check) {
    TutorOperation operation = executor.startTutorOperation(check.timeout());
    operation.followedByAnother(false);
    var trail = new RoutingAuditTrail(check.function());
    long started = trail.startCandidate();
    var observation = new AtomicReference<GatewayExecutor.FailureObservation>();
    try {
      check.call().invoke(new String[] {SYSTEM_PROMPT, USER_PROMPT}, operation, observation);
      trail.succeeded(candidate, started, operation.recoverySucceeded());
    } catch (RuntimeException failure) {
      if (observation.get() != null) {
        trail.failed(candidate, started, observation.get(), true);
      }
      throw failure;
    } finally {
      check.observability().record(trail, null);
    }
  }

  // Con la revisión de la key, como la arma la llamada real.
  private String breakerKey(ModelFunction function, ModelCandidate candidate) {
    var deployment = candidate.deployment();
    var target = new GatewayExecutor.Target(function,
        deployment.provider(), deployment.modelId(), credentialOf.apply(deployment));
    return (revisions == null ? target : revisions.withRevision(target)).breakerKey();
  }

  /** @param revisionsParam revisiones de key; sin ellas, la clave va sin revisión */
  void useRevisions(GatewayTargetRevision revisionsParam) {
    this.revisions = revisionsParam;
  }

  /** @param breakerKey clave del breaker del candidato
   * @return si el proveedor está por volver a usarse después de fallar */
  boolean recovering(String breakerKey) {
    return executor.breakerState(breakerKey)
        .filter(state -> state == CircuitBreaker.State.HALF_OPEN)
        .isPresent();
  }

  /** Lanza la prueba si no hay otra en curso para ese proveedor.
   * @param breakerKey clave del breaker del candidato
   * @param model modelo, solo para el log
   * @param check el pedido de prueba; falla si el modelo no respondió a tiempo */
  void start(String breakerKey, String model, Runnable check) {
    if (!running.add(breakerKey)) {
      return;
    }
    // Corre en otro hilo: lleva la traza del turno que la disparó.
    var trace = MDC.getCopyOfContextMap();
    try {
      runner.execute(() -> run(breakerKey, model, check, trace));
    } catch (RuntimeException rejected) {
      running.remove(breakerKey);
      LOG.warn("Tutor: no se pudo lanzar la prueba del modelo {}", model);
    }
  }

  private void run(String breakerKey, String model, Runnable check, Map<String, String> trace) {
    if (trace != null) {
      MDC.setContextMap(trace);
    }
    try {
      AiCallScope.with(ATTRIBUTION, () -> {
        check.run();
        return null;
      });
      LOG.info("Tutor: el modelo {} respondió la prueba a tiempo; vuelve a usarse", model);
    } catch (RuntimeException failure) {
      LOG.info("Tutor: el modelo {} no pasó la prueba ({}); se sigue con el siguiente",
          model, TutorUnavailability.causeOf(failure));
    } finally {
      running.remove(breakerKey);
      MDC.clear();
    }
  }
}
