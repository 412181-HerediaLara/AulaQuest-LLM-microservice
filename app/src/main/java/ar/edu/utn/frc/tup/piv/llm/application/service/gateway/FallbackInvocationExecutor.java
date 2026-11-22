package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelResponseSchema;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TruncatedModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ejecutor de invocación con fallback de despliegues para funciones de IA.
 */
public class FallbackInvocationExecutor {
  /** Registrador de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(FallbackInvocationExecutor.class);

  /** Repositorio de despliegues. */
  private final ModelDeploymentPort deployments;
  /** Adaptador runtime de invocación. */
  private final ModelInvocationPort adapter;
  /** Decorador del gateway. */
  private final GatewayExecutor executor;
  /** Repositorio de fallbacks. */
  private final FunctionFallbackPort fallbacks;

  /** Validation options for a structured evaluator response.
   * @param profileHash hash of the evaluated profile
   * @param requireExplanation whether explanations are mandatory
   */
  public record EvaluatorValidation(String profileHash, boolean requireExplanation) { }

  // `//` y no Javadoc: Checkstyle exige @param por componente y PMD
  // CommentSize topa el Javadoc en 6 líneas. Componentes: función, despliegue
  // principal, prompts, plazo, claves de puntaje esperadas y pregunta de
  // decisión tipada (null salvo Jev en MODERATOR) y settings de inferencia
  // explícitos (null salvo el evaluador de intentos con perfil de calibración).
  public record InvocationInput(
      ModelFunction function,
      ModelDeploymentSummary primaryDeployment,
      String systemPrompt,
      Duration timeout,
      String userPrompt,
      List<String> expectedScoreKeys,
      DecisionQuestion decision,
      InferenceSettings inference) {

    /** @param functionParam función solicitada
     * @param primaryDeploymentParam despliegue principal
     * @param systemPromptParam instrucciones del sistema
     * @param timeoutParam tiempo de espera
     * @param userPromptParam prompt de usuario
     * @param expectedScoreKeysParam claves esperadas; sin pregunta de decisión */
    public InvocationInput(
        ModelFunction functionParam,
        ModelDeploymentSummary primaryDeploymentParam,
        String systemPromptParam,
        Duration timeoutParam,
        String userPromptParam,
        List<String> expectedScoreKeysParam) {
      this(functionParam, primaryDeploymentParam, systemPromptParam, timeoutParam,
          userPromptParam, expectedScoreKeysParam, null, null);
    }
  }

  /**
   * Crea el ejecutor de fallbacks.
   *
   * @param deploymentsParam repositorio de despliegues
   * @param adapterParam adaptador de invocación de modelo
   * @param executorParam ejecutor del gateway
   * @param fallbacksParam repositorio de fallbacks de función
   */
  public FallbackInvocationExecutor(
      ModelDeploymentPort deploymentsParam,
      ModelInvocationPort adapterParam,
      GatewayExecutor executorParam,
      FunctionFallbackPort fallbacksParam) {
    this.deployments = deploymentsParam;
    this.adapter = adapterParam;
    this.executor = executorParam;
    this.fallbacks = fallbacksParam;
  }

  /** @param input datos de la invocación
   * @return resultado validado */
  public ModelInvocationResult invokeWithFallback(InvocationInput input) {
    return invokeWithFallback(input, (String) null);
  }

  /** @param input datos de la invocación
   * @param expectedProfileHash hash del perfil efectivo persistido
   * @return resultado validado */
  public ModelInvocationResult invokeWithFallback(InvocationInput input, String expectedProfileHash) {
    return invokeWithFallback(input, new EvaluatorValidation(expectedProfileHash, true));
  }

  /** El clasificador del tutor (MODERATOR) tiene un solo intento: su tope
   * sale del plazo del tutor. El TUTOR usa su propia cadena.
   * @param function función invocada
   * @return si el gateway puede reintentar la llamada */
  public static boolean retries(ModelFunction function) {
    return !function.tutorProfile()
        && function != ModelFunction.MODERATOR
        && function != ModelFunction.AUTHORING;
  }

  /** @param input datos de la invocación
   * @param validation hash del perfil y explicación requerida
   * @return resultado validado */
  public ModelInvocationResult invokeWithFallback(
      InvocationInput input, EvaluatorValidation validation) {
    ModelFunction function = input.function();
    ModelDeploymentSummary primaryDeployment = input.primaryDeployment();
    String expectedProfileHash = validation.profileHash();
    long start = System.nanoTime();
    try {
      return withDeployment(function,
          executeDeployment(input, primaryDeployment, input.timeout(), validation),
          primaryDeployment.id(), expectedProfileHash);
    } catch (RuntimeException primaryFailure) {
      requireNonEconomic(primaryFailure);
      if (function == ModelFunction.EVALUATOR || fallbacks == null) {
        throw primaryFailure;
      }
      return tryFallbacks(input, validation, primaryFailure, start);
    }
  }

  private ModelInvocationResult tryFallbacks(InvocationInput input, EvaluatorValidation validation,
      RuntimeException primaryFailure, long start) {
    ModelFunction function = input.function();
    ModelDeploymentSummary primaryDeployment = input.primaryDeployment();
    for (UUID fallbackId : fallbacks.findFallbackDeployments(function)) {
      ModelDeploymentSummary fallbackDeployment = deployments.byId(fallbackId).orElse(null);
      if (fallbackDeployment == null || fallbackDeployment.id().equals(primaryDeployment.id())) {
        continue;
      }
      Duration timeout = fallbackTimeout(function, input.timeout(), start);
      if (!timeout.isPositive()) {
        break;
      }
      try {
        ModelInvocationResult result =
            executeDeployment(input, fallbackDeployment, timeout, validation);
        fallbacks.recordSwitch(
            function,
            "FALLBACK",
            primaryDeployment.id(),
            fallbackDeployment.id(),
            primaryFailure.getClass().getSimpleName());
        return withDeployment(function, result, fallbackDeployment.id(), validation.profileHash());
      } catch (RuntimeException fallbackFailure) {
        requireNonEconomic(fallbackFailure);
        LOG.debug(
            "Fallback deployment {} falló [tipo={}]",
            fallbackId,
            fallbackFailure.getClass().getSimpleName());
      }
    }
    throw primaryFailure;
  }

  // Sin reintentos, los respaldos comparten el tope de la llamada.
  private static Duration fallbackTimeout(ModelFunction function, Duration timeout, long start) {
    return retries(function) ? timeout : timeout.minusNanos(System.nanoTime() - start);
  }

  private static void requireNonEconomic(RuntimeException failure) {
    if (failure instanceof ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure) {
      throw failure;
    }
  }

  private static ModelInvocationResult withDeployment(
      ModelFunction function, ModelInvocationResult result, UUID deploymentId, String profileHash) {
    if (result == null || function != ModelFunction.EVALUATOR) {
      return result;
    }
    return ModelInvocationResult.withEvaluatorContext(result,
        new ModelInvocationResult.EvaluatorContext(deploymentId, profileHash,
            result.profileSnapshotId(), result.systemPrompt(), result.userPrompt()));
  }

  private ModelInvocationResult executeDeployment(
      InvocationInput input,
      ModelDeploymentSummary deployment,
      Duration timeout,
      EvaluatorValidation validation) {
    ModelFunction function = input.function();
    String systemPrompt = input.systemPrompt();
    String userPrompt = input.userPrompt();
    List<String> expectedScoreKeys = input.expectedScoreKeys();
    String expectedProfileHash = validation.profileHash();
    String providerKey = deployment.provider() != null ? deployment.provider().toLowerCase(Locale.ROOT) : "";
    var request = new ModelInvocationRequest(function, systemPrompt, userPrompt, timeout, deployment.modelId())
        .withDecision(input.decision());
    var invocation = new ResolvedModelInvocation(request, deployment).withInference(input.inference());
    int estimatedIn =
        GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    var callSchema = input.inference() != null
        ? ModelResponseSchema.teamEnvelope()
        : expectedScoreKeys != null
        ? ModelResponseSchema.structuredScores(expectedScoreKeys, expectedProfileHash,
            function == ModelFunction.EVALUATOR && validation.requireExplanation())
        : new ModelResponseSchema();
    var spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(function, providerKey, deployment.modelId(),
                deployments.credentialOf(deployment.id()).orElse(null)),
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
                    result -> {
                      TruncatedModelResponseException.rejectTruncatedEvaluator(function, result);
                      callSchema.validate(function, result.text());
                    })),
            new GatewayExecutor.FailurePolicy(
                "El adaptador de "
                    + function.name().toLowerCase(Locale.ROOT)
                    + " superó el timeout de "
                    + timeout.toMillis()
                    + "ms",
                "Fallo al invocar el modelo de " + function.name().toLowerCase(Locale.ROOT),
                ModelTimeoutException::new,
                retries(function)),
            AiCallScope.current());
    return executor.run(spec);
  }

  private static ModelInvocationResult normalized(
      ModelFunction function, ModelInvocationResult result, ModelResponseSchema callSchema) {
    if (result == null) {
      return null;
    }
    String text = callSchema.normalize(function, result.text());
    return java.util.Objects.equals(text, result.text())
        ? result
        : new ModelInvocationResult(text, result.provider(), result.model(), result.inputTokens(),
            result.outputTokens(), result.deploymentId(), result.profileHash(),
            result.profileSnapshotId(), result.systemPrompt(), result.userPrompt(), result.invocationId(),
            result.completion(), result.credentialScope());
  }
}
