package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelResponseSchema;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ejecutor de invocación con fallback de despliegues para funciones de IA.
 */
@SuppressWarnings("PMD.CommentSize")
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

  /** Invoca con fallback de despliegues.
   * @param function función solicitada
   * @param primaryDeployment despliegue principal
   * @param systemPrompt instrucciones del sistema
   * @param timeout tiempo de espera
   * @param userPrompt prompt de usuario
   * @param expectedScoreKeys claves esperadas
   * @return resultado validado */
  @SuppressWarnings("PMD.CommentSize")
  public ModelInvocationResult invokeWithFallback(
      ModelFunction function,
      ModelDeploymentSummary primaryDeployment,
      String systemPrompt,
      Duration timeout,
      String userPrompt,
      List<String> expectedScoreKeys) {
    return invokeWithFallback(function, primaryDeployment, systemPrompt, timeout, userPrompt,
        expectedScoreKeys, (String) null);
  }

  /** Invokes with the expected profile hash for strict EVALUATOR validation.
   * @param function configured function
   * @param primaryDeployment primary model deployment
   * @param systemPrompt system instructions
   * @param timeout invocation timeout
   * @param userPrompt request payload
   * @param expectedScoreKeys rubric unit IDs
   * @param expectedProfileHash persisted profile hash
   * @return validated invocation result */
  public ModelInvocationResult invokeWithFallback(
      ModelFunction function, ModelDeploymentSummary primaryDeployment, String systemPrompt,
      Duration timeout, String userPrompt, List<String> expectedScoreKeys,
      String expectedProfileHash) {
    return invokeWithFallback(function, primaryDeployment, systemPrompt, timeout, userPrompt,
        expectedScoreKeys, new EvaluatorValidation(expectedProfileHash, true));
  }

  /** Invokes with explicit EVALUATOR validation options.
   * @param function configured function
   * @param primaryDeployment primary model deployment
   * @param systemPrompt system instructions
   * @param timeout invocation timeout
   * @param userPrompt request payload
   * @param expectedScoreKeys rubric unit IDs
   * @param validation profile hash and explanation requirement
   * @return validated invocation result */
  public ModelInvocationResult invokeWithFallback(
      ModelFunction function, ModelDeploymentSummary primaryDeployment, String systemPrompt,
      Duration timeout, String userPrompt, List<String> expectedScoreKeys,
      EvaluatorValidation validation) {
    String expectedProfileHash = validation.profileHash();
    try {
      return withDeployment(function,
          executeDeployment(function, primaryDeployment, systemPrompt, userPrompt, timeout,
              expectedScoreKeys, validation),
          primaryDeployment.id(), expectedProfileHash);
    } catch (RuntimeException primaryFailure) {
      if (function == ModelFunction.EVALUATOR || fallbacks == null) {
        throw primaryFailure;
      }
      for (UUID fallbackId : fallbacks.findFallbackDeployments(function)) {
        ModelDeploymentSummary fallbackDeployment = deployments.byId(fallbackId).orElse(null);
        if (fallbackDeployment == null || fallbackDeployment.id().equals(primaryDeployment.id())) {
          continue;
        }
        try {
          ModelInvocationResult result =
              executeDeployment(function, fallbackDeployment, systemPrompt, userPrompt, timeout,
                  expectedScoreKeys, validation);
          fallbacks.recordSwitch(
              function,
              "FALLBACK",
              primaryDeployment.id(),
              fallbackDeployment.id(),
              primaryFailure.getClass().getSimpleName());
          return withDeployment(function, result, fallbackDeployment.id(), expectedProfileHash);
        } catch (RuntimeException fallbackFailure) {
          LOG.debug(
              "Fallback deployment {} falló [tipo={}]",
              fallbackId,
              fallbackFailure.getClass().getSimpleName());
        }
      }
      throw primaryFailure;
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
      ModelFunction function,
      ModelDeploymentSummary deployment,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      List<String> expectedScoreKeys,
      EvaluatorValidation validation) {
    String expectedProfileHash = validation.profileHash();
    String providerKey = deployment.provider() != null ? deployment.provider().toLowerCase(Locale.ROOT) : "";
    var request = new ModelInvocationRequest(function, systemPrompt, userPrompt, timeout, deployment.modelId());
    var invocation = new ResolvedModelInvocation(request, deployment);
    int estimatedIn =
        GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    var callSchema = expectedScoreKeys != null
        ? ModelResponseSchema.structuredScores(expectedScoreKeys, expectedProfileHash,
            function == ModelFunction.EVALUATOR && validation.requireExplanation())
        : new ModelResponseSchema();
    var spec =
        new GatewayExecutor.Spec<>(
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
                    result -> callSchema.validate(function, result.text()))),
            new GatewayExecutor.FailurePolicy(
                "El adaptador de "
                    + function.name().toLowerCase(Locale.ROOT)
                    + " superó el timeout de "
                    + timeout.toMillis()
                    + "ms",
                "Fallo al invocar el modelo de " + function.name().toLowerCase(Locale.ROOT),
                ModelTimeoutException::new,
                function != ModelFunction.TUTOR),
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
            result.profileSnapshotId(), result.systemPrompt(), result.userPrompt(), result.invocationId());
  }
}
