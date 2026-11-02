package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import java.time.Duration;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Llama al modelo del generador para el asistente del evaluador del tutor, por
 * el AI Gateway ({@link GatewayExecutor}: presupuesto, breaker, timeout,
 * reintentos y uso). Rige el modelo del curso si tiene uno, si no el global.
 */
@Component
@DetailedPromptEnabled
public class GatewayEvaluatorAuthoringModel implements EvaluatorAuthoringModelPort {
  /** Espera máxima por llamada. */
  static final Duration TIMEOUT = Duration.ofSeconds(60);

  /** Qué modelo atiende cada función. */
  private final FunctionModelConfigRepository configs;
  /** Despliegues de modelo. */
  private final ModelDeploymentRepository deployments;
  /** Puerto runtime del proveedor. */
  private final ModelInvocationPort adapter;
  /** Decorador común de toda llamada a un proveedor. */
  private final GatewayExecutor executor;

  /** @param configsParam modelo asignado por función
   * @param deploymentsParam despliegues de modelo
   * @param adapterParam puerto runtime del proveedor
   * @param executorParam decorador del AI Gateway */
  public GatewayEvaluatorAuthoringModel(FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam, ModelInvocationPort adapterParam, GatewayExecutor executorParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.adapter = adapterParam;
    this.executor = executorParam;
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
    var config = configs.find(ModelFunction.GENERATOR, scope.courseCohortId())
        .filter(c -> c.enabled())
        .orElseThrow(() -> new IllegalStateException("La función generator no tiene modelo habilitado"));
    var deployment = deployments.byId(config.modelDeploymentId())
        .orElseThrow(() -> new IllegalStateException("El despliegue asignado a generator ya no existe"));
    var invocation = new ResolvedModelInvocation(new ModelInvocationRequest(
        ModelFunction.GENERATOR, systemPrompt, userPrompt, TIMEOUT, deployment.modelId()), deployment, null,
        maxOutputTokens);
    int estimatedIn = GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    var spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.GENERATOR,
            deployment.provider() == null ? "" : deployment.provider().toLowerCase(Locale.ROOT), deployment.modelId(),
            deployments.credentialOf(deployment.id()).orElse(null)),
        new GatewayExecutor.Execution<>(estimatedIn, TIMEOUT, new GatewayExecutor.Callbacks<>(
            () -> adapter.invoke(invocation),
            result -> new int[] {
              result.inputTokens() != null ? result.inputTokens() : estimatedIn,
              result.outputTokens() != null ? result.outputTokens() : GatewayUsageLog.estimateTokens(result.text())
            },
            GatewayEvaluatorAuthoringModel::requireText)),
        new GatewayExecutor.FailurePolicy(
            "El modelo del asistente superó el timeout de " + TIMEOUT.toMillis() + "ms",
            "Fallo al invocar el modelo del asistente del evaluador",
            ModelTimeoutException::new,
            true),
        scope);
    return executor.run(spec);
  }

  private static void requireText(ModelInvocationResult result) {
    if (result.text() == null || result.text().isBlank()) {
      throw new InvalidModelResponseException("La respuesta del modelo llegó vacía");
    }
  }
}
