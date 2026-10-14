package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayFailureSignal;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorOperation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingAuditTrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelResponseSchema;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** El caso de uso de `LLM-S01-H10` y `LLM-EP02-H02`: resuelve la función contra
 * {@link FunctionModelConfigRepository}, selecciona el despliegue persistido
 * y lo invoca con el {@link ModelInvocationPort} runtime a través del
 * {@link GatewayExecutor} (presupuesto, breaker, timeout, reintentos, registro
 * de uso), validando la respuesta contra el schema.
 * Permite alternar proveedores en runtime sin redespliegue (CA2). */
@Service
public class ModelInvocationService {
  /** Cantidad de puertos runtime esperada en producción. */
  private static final int EXPECTED_RUNTIME_ADAPTERS = 1;
  /** Diagnóstico técnico sin causas, prompts, respuestas ni credenciales. */
  private static final Logger LOG = LoggerFactory.getLogger(ModelInvocationService.class);

  /** Configuración de qué modelo atiende cada función de IA. */
  private final FunctionModelConfigRepository configs;
  /** Repositorio de deployments, de donde se toma proveedor y modelo. */
  private final ModelDeploymentRepository deployments;
  /** Puerto runtime único; el proveedor concreto se selecciona en
   * {@code ProviderRegistry}. */
  private final ModelInvocationPort adapter;
  /** Decorador de presupuesto/breaker/timeout/reintentos/uso del AI Gateway. */
  private final GatewayExecutor executor;
  /** Cadena administrativa inmutable durante una operación TUTOR. */
  private final ModelCandidateChainPort candidateChains;
  /** Revalidación viva inmediatamente antes de cada inferencia TUTOR. */
  private final CandidateEligibilityService candidateEligibility;
  /** Auditoría durable y métricas del recorrido TUTOR. */
  private final RoutingObservability routingObservability;

  /** @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adaptersParam adaptadores de invocación disponibles, uno
   * @param executorParam decorador del AI Gateway
   * @param routingParam selección, elegibilidad y observabilidad TUTOR */
  @org.springframework.beans.factory.annotation.Autowired
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      List<ModelInvocationPort> adaptersParam,
      GatewayExecutor executorParam,
      TutorRoutingDependencies routingParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.adapter = singleRuntimeAdapter(adaptersParam);
    this.executor = executorParam;
    this.candidateChains = routingParam.chains();
    this.candidateEligibility = routingParam.eligibility();
    this.routingObservability = routingParam.observability();
  }

  /** @param configsParam configuración de funciones
   * @param deploymentsParam repositorio de deployments
   * @param adaptersParam adaptadores runtime
   * @param executorParam decorador del AI Gateway
   * @param candidateChainsParam cadena TUTOR
   * @param candidateEligibilityParam elegibilidad de candidatos */
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      List<ModelInvocationPort> adaptersParam,
      GatewayExecutor executorParam,
      ModelCandidateChainPort candidateChainsParam,
      CandidateEligibilityService candidateEligibilityParam) {
    this(configsParam, deploymentsParam, adaptersParam, executorParam,
        new TutorRoutingDependencies(candidateChainsParam, candidateEligibilityParam, null));
  }

  /** Constructor compatible para pruebas sin cadena administrativa.
   * @param configsParam configuración de funciones
   * @param deploymentsParam repositorio de deployments
   * @param adaptersParam adaptadores runtime
   * @param executorParam decorador del AI Gateway */
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      List<ModelInvocationPort> adaptersParam,
      GatewayExecutor executorParam) {
    this(configsParam, deploymentsParam, adaptersParam, executorParam,
        new TutorRoutingDependencies(null, null, null));
  }

  /** @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adaptersParam adaptadores de invocación disponibles, uno
   * @param policy política de reintentos/circuit breaker a aplicar
   * @param budget presupuesto diario por función
   * @param usageLog registro de uso/costo/latencia */
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      List<ModelInvocationPort> adaptersParam,
      GatewayPolicy policy,
      GatewayBudget budget,
      GatewayUsageLog usageLog) {
    this(configsParam, deploymentsParam, adaptersParam, new GatewayExecutor(policy, budget, usageLog),
        null, null);
  }

  /** Sin reintentos, breaker ni presupuesto: comportamiento previo a EP-02·H03.
   * @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adaptersParam adaptadores de invocación disponibles, uno */
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      List<ModelInvocationPort> adaptersParam) {
    this(configsParam, deploymentsParam, adaptersParam, GatewayExecutor.disabled(), null, null);
  }

  /** Constructor de conveniencia con un único adaptador (para tests).
   * @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adapterParam único adaptador de invocación disponible */
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      ModelInvocationPort adapterParam) {
    this(configsParam, deploymentsParam, adapterParam, GatewayExecutor.disabled());
  }

  /** Constructor de conveniencia con un único adaptador y executor explícito.
   * @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adapterParam único adaptador runtime
   * @param executorParam decorador del AI Gateway */
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      ModelInvocationPort adapterParam,
      GatewayExecutor executorParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.adapter = adapterParam;
    this.executor = executorParam;
    this.candidateChains = null;
    this.candidateEligibility = null;
    this.routingObservability = null;
  }

  /** @param function función de IA
   * @param systemPrompt prompt de sistema
   * @param userPrompt prompt de usuario
   * @param timeout timeout de invocación
   * @return resultado ya validado
   * @throws IllegalStateException si no hay modelo */
  public ModelInvocationResult invoke(
      ModelFunction function, String systemPrompt, String userPrompt, Duration timeout) {
    return invokeInternal(function, systemPrompt, userPrompt, timeout, null, null);
  }

  /** @param function función de IA
   * @param systemPrompt prompt del sistema
   * @param userPrompt prompt del usuario
   * @param timeout timeout de invocación
   * @param expectedScoreKeys claves de la rúbrica, o null para las default
   * @return resultado ya validado */
  public ModelInvocationResult invoke(
      ModelFunction function,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      List<String> expectedScoreKeys) {
    return invokeInternal(function, systemPrompt, userPrompt, timeout, expectedScoreKeys, null);
  }

  /** @param function función solicitada
   * @param systemPrompt instrucciones del sistema
   * @param userPrompt contenido del usuario
   * @param timeout plazo de la invocación
   * @param actor identidad y correlación existentes
   * @return resultado validado */
  public ModelInvocationResult invokeWithActor(
      ModelFunction function,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      CallerIdentity actor) {
    return invokeInternal(function, systemPrompt, userPrompt, timeout, null, actor);
  }

  private ModelInvocationResult invokeInternal(
      ModelFunction function, String systemPrompt, String userPrompt, Duration timeout,
      List<String> expectedScoreKeys, CallerIdentity actor) {
    if (function == ModelFunction.TUTOR && candidateChains != null) {
      return invokeTutor(systemPrompt, userPrompt, timeout, expectedScoreKeys, actor);
    }
    TutorOperation operation = function == ModelFunction.TUTOR ? executor.startTutorOperation(timeout) : null;
    var config =
        assignmentFor(function)
            .orElseThrow(
                () ->
                    configurationFailure(function, "La función " + name(function) + " no tiene modelo asignado"));
    if (!config.enabled()) {
      throw configurationFailure(function, "La función " + name(function) + " está deshabilitada");
    }

    // Desde la V26, proveedor y modelo salen del despliegue asignado.
    var deployment =
        deployments
            .byId(config.modelDeploymentId())
            .orElseThrow(
                () ->
                    configurationFailure(function, "El despliegue asignado a " + name(function) + " ya no existe"));
    String providerKey =
        deployment.provider() != null ? deployment.provider().toLowerCase(Locale.ROOT) : "";

    if (operation != null && !operation.examineCandidate()) {
      var facts = GatewayFailureSignal.gateway(Signal.DEADLINE_EXHAUSTED);
      var decision = new InvocationFailurePolicy().decide(function, facts.signal(), facts.failure());
      recordTutorFailure(deployment, new GatewayExecutor.FailureObservation(facts, decision,
          operation.attempts()));
      executor.recordTutorDeadlineBeforeCandidate(providerKey, deployment.modelId());
      throw new ModelTimeoutException("Se agotó el plazo de la operación TUTOR");
    }

    var request =
        new ModelInvocationRequest(
            function, systemPrompt, userPrompt, timeout, deployment.modelId());
    var invocation = new ResolvedModelInvocation(request, deployment);
    int estimatedIn =
        GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    var callSchema =
        expectedScoreKeys != null
            ? new ModelResponseSchema(expectedScoreKeys)
            : new ModelResponseSchema();
    Function<Duration, ModelInvocationResult> timedCall = operation == null ? null
        : effectiveTimeout -> normalized(function, adapter.invoke(new ResolvedModelInvocation(
            new ModelInvocationRequest(function, systemPrompt, userPrompt,
                effectiveTimeout, deployment.modelId(), false), deployment, operation)), callSchema);
    var spec = new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(function, providerKey, deployment.modelId()),
            new GatewayExecutor.Execution<>(
                estimatedIn,
                timeout,
                new GatewayExecutor.Callbacks<>(
                    () -> normalized(function, adapter.invoke(invocation), callSchema),
                    result ->
                        new int[] {
                          result.inputTokens() != null ? result.inputTokens() : estimatedIn,
                          result.outputTokens() != null
                              ? result.outputTokens()
                              : GatewayUsageLog.estimateTokens(result.text())
                        },
                    result -> callSchema.validate(function, result.text())), timedCall),
            new GatewayExecutor.FailurePolicy(
                "El adaptador de "
                    + name(function)
                    + " superó el timeout de "
                    + timeout.toMillis()
                    + "ms",
                "Fallo al invocar el modelo de " + name(function),
                ModelTimeoutException::new,
                retries(function)),
            AiCallScope.current());
    return function == ModelFunction.TUTOR
        ? executor.runTutor(spec, operation,
            observation -> recordTutorFailure(deployment, observation))
        : executor.run(spec);
  }

  // ADR-027: la asignación del curso de la llamada; si no la personalizó, la global.
  private Optional<FunctionModelConfigRepository.Config> assignmentFor(ModelFunction function) {
    UUID course = AiCallScope.current().courseCohortId();
    return course == null ? configs.find(function) : configs.find(function, course).or(() -> configs.find(function));
  }

  private ModelInvocationResult invokeTutor(
      String systemPrompt, String userPrompt, Duration timeout, List<String> expectedScoreKeys,
      CallerIdentity actor) {
    TutorOperation operation = executor.startTutorOperation(timeout);
    var trail = new RoutingAuditTrail();
    try {
      UUID course = AiCallScope.current().courseCohortId();
      // ADR-027: la cadena del curso si la personalizó; sin curso, la global de siempre.
      var courseChain = course == null ? null : candidateChains.loadRuntime(ModelFunction.TUTOR, course);
      var chain = courseChain != null ? courseChain : candidateChains.loadRuntime(ModelFunction.TUTOR);
      if (!chain.enabled()) {
        throw configurationFailure(ModelFunction.TUTOR, "La función tutor está deshabilitada");
      }
      var failures = new TutorFailures(operation, trail);
      for (var candidate : chain.candidates()) {
        long candidateStarted = trail.startCandidate();
        guardCandidate(candidate, operation, failures, trail);
        if (!candidateEligibility.isEligible(candidate)) {
          trail.skipped(candidate, candidateStarted);
          continue;
        }
        var access = access(candidate);
        if (!failures.allows(access)) {
          trail.skipped(candidate, candidateStarted);
          continue;
        }
        int attemptsBefore = operation.attempts();
        var attempt = attemptCandidate(candidate, systemPrompt, userPrompt, timeout,
            expectedScoreKeys, operation);
        if (attempt.result() != null) {
          trail.succeeded(candidate, candidateStarted, operation.recoverySucceeded());
          return attempt.result();
        }
        trail.failed(candidate, candidateStarted, attempt.failure().observation(),
            operation.attempts() > attemptsBefore);
        failures.record(candidate, attempt.failure(), access);
      }
      trail.exhausted();
      failures.exhausted();
      throw new ProviderUnavailableException("La función tutor no tiene candidato invocable");
    } finally {
      if (routingObservability != null) {
        routingObservability.record(trail, actor);
      }
    }
  }

  private void guardCandidate(
      ModelCandidateChainPort.ModelCandidate candidate, TutorOperation operation,
      TutorFailures failures, RoutingAuditTrail trail) {
    if (failures.present() && !operation.canAttempt()) {
      failures.cannotContinue();
    }
    if (!operation.examineCandidate()) {
      trail.exhausted();
      throw deadlineExhausted(candidate, operation);
    }
  }

  private static InvocationFailurePolicy.Access access(ModelCandidateChainPort.ModelCandidate candidate) {
    return new InvocationFailurePolicy.Access(candidate.deployment().provider(), candidate.credentialId());
  }

  private CandidateAttempt attemptCandidate(
      ModelCandidateChainPort.ModelCandidate candidate,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      List<String> expectedScoreKeys,
      TutorOperation operation) {
    var observation = new AtomicReference<GatewayExecutor.FailureObservation>();
    try {
      return new CandidateAttempt(invokeTutorCandidate(candidate, systemPrompt, userPrompt, timeout,
          expectedScoreKeys, operation, observation), null);
    } catch (RuntimeException failure) {
      var observed = observation.get();
      if (observed == null) {
        throw failure;
      }
      return new CandidateAttempt(null, new CandidateFailure(failure, observed));
    }
  }

  private record CandidateAttempt(ModelInvocationResult result, CandidateFailure failure) { }

  private record CandidateFailure(
      RuntimeException exception, GatewayExecutor.FailureObservation observation) { }

  /** Conserva el estado necesario para decidir el avance entre candidatos TUTOR. */
  private final class TutorFailures {
    /** Operación compartida por todos los candidatos del recorrido. */
    private final TutorOperation operation;
    /** Historia segura de la misma operación. */
    private final RoutingAuditTrail trail;
    /** Último fallo de candidato que habilitó avanzar. */
    private RuntimeException failure;
    /** Decisión obtenida para el último fallo de candidato. */
    private InvocationFailurePolicy.Decision decision;
    /** Acceso asociado al último fallo de candidato. */
    private InvocationFailurePolicy.Access access;

    /**
     * Crea el acumulador para una única operación TUTOR.
     *
     * @param operationParam operación compartida por el recorrido
     * @param trailParam auditoría del mismo recorrido
     */
    private TutorFailures(TutorOperation operationParam, RoutingAuditTrail trailParam) {
      operation = operationParam;
      trail = trailParam;
    }

    private boolean present() {
      return failure != null;
    }

    private boolean allows(InvocationFailurePolicy.Access candidate) {
      return decision == null || decision.allowsNext(access, candidate, operation.canAttempt());
    }

    private void record(ModelCandidateChainPort.ModelCandidate candidate, CandidateFailure candidateFailure,
        InvocationFailurePolicy.Access candidateAccess) {
      recordTutorFailure(candidate.deployment(), candidateFailure.observation());
      if (candidateFailure.observation().decision().action() == Action.STOP) {
        throw candidateFailure.exception();
      }
      failure = candidateFailure.exception();
      decision = candidateFailure.observation().decision();
      access = candidateAccess;
    }

    private void exhausted() {
      recordTutorTerminal("CANDIDATES_EXHAUSTED", operation.attempts());
      if (failure != null) {
        throw failure;
      }
    }

    private void cannotContinue() {
      trail.exhausted();
      String terminal = operation.remaining().isZero()
          ? "DEADLINE_EXHAUSTED" : "ATTEMPT_LIMIT_EXHAUSTED";
      recordTutorTerminal(terminal, operation.attempts());
      throw failure;
    }
  }

  private ModelTimeoutException deadlineExhausted(
      ModelCandidateChainPort.ModelCandidate candidate, TutorOperation operation) {
    var facts = GatewayFailureSignal.gateway(Signal.DEADLINE_EXHAUSTED);
    var decision = new InvocationFailurePolicy().decide(ModelFunction.TUTOR, facts.signal(), facts.failure());
    recordTutorFailure(candidate.deployment(),
        new GatewayExecutor.FailureObservation(facts, decision, operation.attempts()));
    executor.recordTutorDeadlineBeforeCandidate(candidate.deployment().provider(), candidate.deployment().modelId());
    return new ModelTimeoutException("Se agotó el plazo de la operación TUTOR");
  }

  private ModelInvocationResult invokeTutorCandidate(
      ModelCandidateChainPort.ModelCandidate candidate,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      List<String> expectedScoreKeys,
      TutorOperation operation,
      AtomicReference<GatewayExecutor.FailureObservation> observation) {
    var deployment = candidate.deployment();
    var schema = expectedScoreKeys == null ? new ModelResponseSchema() : new ModelResponseSchema(expectedScoreKeys);
    int estimatedIn = GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    Function<Duration, ModelInvocationResult> timedCall = effectiveTimeout -> normalized(ModelFunction.TUTOR,
        adapter.invoke(new ResolvedModelInvocation(new ModelInvocationRequest(ModelFunction.TUTOR, systemPrompt,
            userPrompt, effectiveTimeout, deployment.modelId(), false), deployment, operation)), schema);
    var spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.TUTOR, deployment.provider(), deployment.modelId()),
        new GatewayExecutor.Execution<>(estimatedIn, timeout,
            new GatewayExecutor.Callbacks<>(
                () -> normalized(ModelFunction.TUTOR, adapter.invoke(new ResolvedModelInvocation(
                    new ModelInvocationRequest(ModelFunction.TUTOR, systemPrompt, userPrompt, timeout,
                        deployment.modelId()), deployment)), schema),
                result -> new int[] {result.inputTokens() != null ? result.inputTokens() : estimatedIn,
                    result.outputTokens() != null ? result.outputTokens()
                        : GatewayUsageLog.estimateTokens(result.text())},
                result -> schema.validate(ModelFunction.TUTOR, result.text())), timedCall),
        new GatewayExecutor.FailurePolicy("El adaptador de tutor superó el timeout de "
            + timeout.toMillis() + "ms", "Fallo al invocar el modelo de tutor",
            ModelTimeoutException::new, false),
        AiCallScope.current());
    return executor.runTutor(spec, operation, observation::set);
  }

  private IllegalStateException configurationFailure(ModelFunction function, String message) {
    if (function == ModelFunction.TUTOR) {
      var facts = GatewayFailureSignal.gateway(Signal.FUNCTION_UNAVAILABLE);
      var decision = new InvocationFailurePolicy().decide(function, facts.signal(), facts.failure());
      recordTutorFailure(null, new GatewayExecutor.FailureObservation(facts, decision, 0));
    }
    return new IllegalStateException(message);
  }

  private void recordTutorFailure(
      ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary deployment,
      GatewayExecutor.FailureObservation observation) {
    String progress = observation.decision().action().name();
    String terminal = observation.decision().action() == Action.STOP ? "STOP" : "NONE";
    LOG.warn("AI Gateway function=TUTOR deployment={} provider={} model={} signal={} category={} httpStatus={}"
            + " action={} constraint={} progress={} terminal={} attempts={}",
        deployment == null ? null : deployment.id(), deployment == null ? null : deployment.provider(),
        deployment == null ? null : deployment.modelId(), observation.facts().signal(),
        observation.facts().failure().category(), observation.facts().failure().httpStatus(),
        observation.decision().action(), observation.decision().nextConstraint(), progress, terminal,
        observation.attempts());
  }

  private void recordTutorTerminal(String terminal, int attempts) {
    LOG.warn("AI Gateway function=TUTOR progress=CHAIN_FINISHED terminal={} attempts={}", terminal,
        attempts);
  }

  /** El tutor no reintenta: el API Gateway corta a los 3 s, así que un segundo
   * intento nunca llega a tiempo y conviene responder `unavailable` enseguida.
   * MODERATOR (clasificador de intención) corre dentro de ese mismo plazo.
   * @param function función de IA invocada
   * @return si el gateway puede reintentar fallas transitorias */
  private static boolean retries(ModelFunction function) {
    return function != ModelFunction.TUTOR && function != ModelFunction.MODERATOR;
  }

  /** @param function función de IA invocada
   * @param result respuesta cruda del adaptador
   * @param callSchema schema a utilizar para normalizar la respuesta
   * @return la respuesta con el texto ya normalizado para validarla */
  private ModelInvocationResult normalized(
      ModelFunction function, ModelInvocationResult result, ModelResponseSchema callSchema) {
    String text = callSchema.normalize(function, result.text());
    return Objects.equals(text, result.text())
        ? result
        : new ModelInvocationResult(
            text, result.provider(), result.model(), result.inputTokens(), result.outputTokens());
  }

  private String name(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  private static ModelInvocationPort singleRuntimeAdapter(List<ModelInvocationPort> adapters) {
    if (adapters == null || adapters.isEmpty()) {
      throw new IllegalStateException("No hay ModelInvocationPort runtime registrado");
    }
    if (adapters.size() != EXPECTED_RUNTIME_ADAPTERS) {
      throw new IllegalStateException("Debe existir un único ModelInvocationPort runtime registrado");
    }
    return adapters.get(0);
  }
}
