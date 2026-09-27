package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelResponseSchema;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** El caso de uso de `LLM-S01-H10` y `LLM-EP02-H02`: resuelve la función contra
 * {@link FunctionModelConfigRepository}, selecciona el {@link
 * ModelInvocationPort} según el proveedor configurado en la base de datos y lo
 * invoca a través del {@link GatewayExecutor} (presupuesto, breaker, timeout,
 * reintentos, registro de uso), validando la respuesta contra el schema.
 * Permite alternar proveedores en runtime sin redespliegue (CA2). */
@Service
public class ModelInvocationService {
  /** Configuración de qué modelo atiende cada función de IA. */
  private final FunctionModelConfigRepository configs;
  /** Repositorio de deployments, de donde se toma proveedor y modelo. */
  private final ModelDeploymentRepository deployments;
  /** Adaptadores de invocación disponibles, indexados por nombre de proveedor en
   * minúsculas. */
  private final Map<String, ModelInvocationPort> adapters;
  /** Valida la respuesta del modelo contra el schema esperado por función. */
  private final ModelResponseSchema schema = new ModelResponseSchema();
  /** Decorador de presupuesto/breaker/timeout/reintentos/uso del AI Gateway. */
  private final GatewayExecutor executor;

  /** @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adaptersParam adaptadores de invocación disponibles, uno
   * @param executorParam decorador del AI Gateway */
  @org.springframework.beans.factory.annotation.Autowired
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      List<ModelInvocationPort> adaptersParam,
      GatewayExecutor executorParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.adapters =
        adaptersParam.stream()
            .collect(
                Collectors.toMap(
                    port -> port.provider().toLowerCase(Locale.ROOT),
                    Function.identity(),
                    (existing, replacement) -> existing));
    this.executor = executorParam;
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
    this(configsParam, deploymentsParam, adaptersParam, new GatewayExecutor(policy, budget, usageLog));
  }

  /** Sin reintentos, breaker ni presupuesto: comportamiento previo a EP-02·H03.
   * @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adaptersParam adaptadores de invocación disponibles, uno */
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      List<ModelInvocationPort> adaptersParam) {
    this(configsParam, deploymentsParam, adaptersParam, GatewayExecutor.disabled());
  }

  /** Constructor de conveniencia con un único adaptador (para tests).
   * @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adapter único adaptador de invocación disponible */
  public ModelInvocationService(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      ModelInvocationPort adapter) {
    this(configsParam, deploymentsParam, List.of(adapter));
  }

  /** @param function función de IA a invocar
   * @param systemPrompt prompt de sistema
   * @param userPrompt prompt de usuario
   * @param timeout timeout de la invocación
   * @return resultado ya validado contra el schema de la función
   * @throws IllegalStateException si la función no tiene modelo asignado */
  public ModelInvocationResult invoke(
      ModelFunction function, String systemPrompt, String userPrompt, Duration timeout) {
    var config =
        configs
            .find(function)
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "La función " + name(function) + " no tiene modelo asignado"));
    if (!config.enabled()) {
      throw new IllegalStateException("La función " + name(function) + " está deshabilitada");
    }

    // Desde la V26 la asignación guarda el despliegue; proveedor y modelo
    // salen de ahí.
    var deployment =
        deployments
            .byId(config.modelDeploymentId())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "El despliegue asignado a " + name(function) + " ya no existe"));
    String providerKey =
        deployment.provider() != null ? deployment.provider().toLowerCase(Locale.ROOT) : "";
    // Intenta primero un port específico para el proveedor; si no existe,
    // cae al port genérico "deployment-selected" (LangChain4jModelAdapter),
    // que delega a ProviderRegistry y atiende cualquier AiProviderAdapter
    // instalado, incluyendo el proveedor fake.
    ModelInvocationPort adapter = adapters.getOrDefault(providerKey,
        adapters.get("deployment-selected"));
    if (adapter == null) {
      throw new IllegalStateException(
          "No hay adaptador registrado para el proveedor '"
              + deployment.provider()
              + "' asignado a "
              + name(function));
    }

    var request =
        new ModelInvocationRequest(
            function, systemPrompt, userPrompt, timeout, deployment.modelId());
    int estimatedIn =
        GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    return executor.run(
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(function, providerKey, deployment.modelId()),
            new GatewayExecutor.Execution<>(
                estimatedIn,
                timeout,
                new GatewayExecutor.Callbacks<>(
                    () -> adapter.invoke(request),
                    result ->
                        new int[] {
                          result.inputTokens() != null ? result.inputTokens() : estimatedIn,
                          result.outputTokens() != null
                              ? result.outputTokens()
                              : GatewayUsageLog.estimateTokens(result.text())
                        },
                    result -> schema.validate(function, result.text()))),
            new GatewayExecutor.FailurePolicy(
                "El adaptador de "
                    + name(function)
                    + " superó el timeout de "
                    + timeout.toMillis()
                    + "ms",
                "Fallo al invocar el modelo de " + name(function),
                ModelTimeoutException::new,
                true)));
  }

  private String name(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }
}
