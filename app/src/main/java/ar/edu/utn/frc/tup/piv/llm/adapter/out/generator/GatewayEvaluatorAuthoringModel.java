package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRateLimits;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GeneratorCallProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AuthoringModelScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Llama al modelo del generador para el asistente del evaluador del tutor, por
 * el AI Gateway ({@link GatewayExecutor}: presupuesto, breaker, timeout,
 * reintentos y uso). Rige el modelo elegido en el pedido; sin él, el del curso
 * si tiene uno, si no el global.
 */
@Component
public class GatewayEvaluatorAuthoringModel implements EvaluatorAuthoringModelPort {
  /** Reintentos por llamada cuando el proveedor limita (429). */
  static final int RATE_LIMIT_RETRIES = 3;
  /** Primera espera ante un límite; después se duplica. */
  static final Duration FIRST_WAIT = Duration.ofSeconds(15);
  /** Espera más larga entre reintentos. */
  static final Duration MAX_WAIT = Duration.ofSeconds(60);
  /** Registro de fallas y esperas, sin prompts ni secretos. */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayEvaluatorAuthoringModel.class);

  /** Qué modelo atiende cada función. */
  private final FunctionModelConfigRepository configs;
  /** Despliegues de modelo. */
  private final ModelDeploymentRepository deployments;
  /** Puerto runtime del proveedor. */
  private final ModelInvocationPort adapter;
  /** Decorador común de toda llamada a un proveedor. */
  private final GatewayExecutor executor;
  /** Espera entre reintentos por límite. */
  private final Pause pause;
  /** Espera máxima por llamada (`llm.generator.call-timeout`). */
  private final Duration timeout;
  /** Función de IA de esta instancia: GENERATOR salvo {@link #forFunction}. */
  private final ModelFunction function;

  /** Instancia del bean: atiende a GENERATOR, como siempre.
   * @param configsParam modelo asignado por función
   * @param deploymentsParam despliegues de modelo
   * @param adapterParam puerto runtime del proveedor
   * @param executorParam decorador del AI Gateway
   * @param callParam espera máxima por llamada */
  @Autowired
  public GatewayEvaluatorAuthoringModel(FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam, ModelInvocationPort adapterParam, GatewayExecutor executorParam,
      GeneratorCallProperties callParam) {
    this(configsParam, deploymentsParam, adapterParam, executorParam, Thread::sleep, callParam.callTimeout());
  }

  GatewayEvaluatorAuthoringModel(FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam, ModelInvocationPort adapterParam, GatewayExecutor executorParam) {
    this(configsParam, deploymentsParam, adapterParam, executorParam, Thread::sleep,
        GeneratorCallProperties.DEFAULT_TIMEOUT);
  }

  GatewayEvaluatorAuthoringModel(FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam, ModelInvocationPort adapterParam, GatewayExecutor executorParam,
      Pause pauseParam) {
    this(configsParam, deploymentsParam, adapterParam, executorParam, pauseParam,
        GeneratorCallProperties.DEFAULT_TIMEOUT);
  }

  GatewayEvaluatorAuthoringModel(FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam, ModelInvocationPort adapterParam, GatewayExecutor executorParam,
      Pause pauseParam, Duration timeoutParam) {
    this(configsParam, deploymentsParam, adapterParam, executorParam, pauseParam, timeoutParam,
        ModelFunction.GENERATOR);
  }

  private GatewayEvaluatorAuthoringModel(FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam, ModelInvocationPort adapterParam, GatewayExecutor executorParam,
      Pause pauseParam, Duration timeoutParam, ModelFunction functionParam) {
    this.timeout = timeoutParam;
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.adapter = adapterParam;
    this.executor = executorParam;
    this.pause = pauseParam;
    this.function = functionParam;
  }

  /** Mismo cableado para otra función de IA (ej. el copiloto de calibración).
   * Sin llamarlo, sigue siendo GENERATOR y los llamadores no cambian.
   * @param target función que atenderá la nueva instancia
   * @return esta instancia si ya es esa función; si no, otra igual */
  public GatewayEvaluatorAuthoringModel forFunction(ModelFunction target) {
    if (target == function) {
      return this;
    }
    return new GatewayEvaluatorAuthoringModel(configs, deployments, adapter, executor, pause, timeout, target);
  }

  /** {@inheritDoc}
   * @throws IllegalStateException si el generador no tiene modelo usable */
  @Override
  public ModelInvocationResult ask(String systemPrompt, String userPrompt) {
    return call(systemPrompt, userPrompt, null);
  }

  /** {@inheritDoc}
   * @throws IllegalStateException si el generador no tiene modelo usable */
  @Override
  public ModelInvocationResult ask(String systemPrompt, String userPrompt, int maxOutputTokens) {
    return call(systemPrompt, userPrompt, maxOutputTokens);
  }

  private ModelInvocationResult call(String systemPrompt, String userPrompt, Integer maxOutputTokens) {
    var scope = AiCallScope.current();
    var deployment = deploymentOf(scope.courseCohortId());
    var invocation = new ResolvedModelInvocation(new ModelInvocationRequest(
        function, systemPrompt, userPrompt, timeout, deployment.modelId()), deployment, null,
        maxOutputTokens);
    int estimatedIn = GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    var spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(function,
            deployment.provider() == null ? "" : deployment.provider().toLowerCase(Locale.ROOT), deployment.modelId(),
            deployments.credentialOf(deployment.id()).orElse(null)),
        new GatewayExecutor.Execution<>(estimatedIn, timeout, new GatewayExecutor.Callbacks<>(
            () -> adapter.invoke(invocation),
            result -> new int[] {
              result.inputTokens() != null ? result.inputTokens() : estimatedIn,
              result.outputTokens() != null ? result.outputTokens() : GatewayUsageLog.estimateTokens(result.text())
            },
            result -> requireText(result))),
        new GatewayExecutor.FailurePolicy(
            "El modelo del asistente superó el timeout de " + timeout.toMillis() + "ms",
            "Fallo al invocar el modelo del asistente del evaluador",
            ModelTimeoutException::new,
            true),
        scope);
    return runWithRetries(spec, deployment.modelId());
  }

  // El modelo elegido manda (solo para GENERATOR); sin elección rige el de la
  // función (curso o global). Ambos caminos terminan en el mismo AI Gateway.
  private ModelDeploymentSummary deploymentOf(UUID courseCohortId) {
    var name = function.name().toLowerCase(Locale.ROOT);
    var config = FunctionAvailabilityResolver.ORGANIZATION_ONLY.organization(FunctionAvailabilityResolver.query(
            function, null, () -> configs.find(function, courseCohortId)
                .map(FunctionModelConfigRepository.Config::toConfiguration)))
        .organizationConfig()
        .orElseThrow(() -> new IllegalStateException("La función " + name + " no tiene modelo habilitado"));
    var chosen = function == ModelFunction.GENERATOR ? AuthoringModelScope.current() : Optional.<UUID>empty();
    if (chosen.isPresent()) {
      return deployments.byId(chosen.get())
          .orElseThrow(() -> new IllegalStateException("El modelo elegido para generar ya no existe"));
    }
    return deployments.byId(config.modelDeploymentId())
        .orElseThrow(() -> new IllegalStateException("El despliegue asignado a " + name + " ya no existe"));
  }

  // Una propuesta hace varias llamadas seguidas (niveles y un caso por nivel):
  // con una cuenta gratuita (Groq) la cuarta supera la cuota por minuto y el
  // proveedor contesta 429. Esperar deja terminar la propuesta en vez de
  // perder el intento del trabajo. Cualquier otra falla sube como antes.
  private ModelInvocationResult runWithRetries(GatewayExecutor.Spec<ModelInvocationResult> spec, String modelId) {
    for (int attempt = 0; ; attempt++) {
      try {
        return executor.run(spec);
      } catch (ModelUnavailableException failure) {
        var provider = providerFailure(failure);
        LOG.warn("Falló el modelo {} del asistente del evaluador: código {}, categoría {}", modelId,
            provider == null ? "desconocido" : provider.code(), provider == null ? "desconocida" : provider.category());
        if (!rateLimited(provider) || attempt >= RATE_LIMIT_RETRIES || !waited(modelId, attempt)) {
          throw failure;
        }
      }
    }
  }

  // Falso si el trabajo se detuvo durante la espera: sube la falla del 429.
  private boolean waited(String modelId, int attempt) {
    Duration wait = waitFor(attempt);
    LOG.warn("El proveedor limitó al asistente del evaluador ({}): reintento {} de {} en {} s",
        modelId, attempt + 1, RATE_LIMIT_RETRIES, wait.toSeconds());
    try {
      pause.sleep(wait.toMillis());
      return true;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  static Duration waitFor(int attempt) {
    Duration wait = FIRST_WAIT.multipliedBy(1L << Math.min(attempt, RATE_LIMIT_RETRIES));
    return wait.compareTo(MAX_WAIT) > 0 ? MAX_WAIT : wait;
  }

  private static ProviderException providerFailure(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof ProviderException provider) {
        return provider;
      }
    }
    return null;
  }

  private static boolean rateLimited(ProviderException failure) {
    return ProviderRateLimits.isRateLimited(failure);
  }

  private static void requireText(ModelInvocationResult result) {
    if (result.text() == null || result.text().isBlank()) {
      throw new InvalidModelResponseException("La respuesta del modelo llegó vacía");
    }
  }

  /** Espera entre reintentos. */
  @FunctionalInterface
  interface Pause {
    /** @param millis cuánto esperar
     * @throws InterruptedException si se detiene el trabajo */
    void sleep(long millis) throws InterruptedException;
  }
}
