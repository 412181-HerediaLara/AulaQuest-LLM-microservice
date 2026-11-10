package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.QuestionModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.PolicyRouting;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PersonalKeyFailureException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionModelFailureException;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Llama al modelo de la función generador por el AI Gateway, sin tocarlo.
 * Usa el {@link GatewayExecutor} (presupuesto, breaker, timeout, reintentos
 * y uso) y valida el JSON en el generador, porque ModelResponseSchema no
 * conoce esta función. Se asigna con PUT /api/llm/model-assignments/generator.
 */
public final class GatewayQuestionModel implements QuestionModelPort {

  /** Espera máxima por llamada si no se indica otra. */
  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

  /**
   * Mensaje con el que el AI Gateway avisa que el proveedor falló después de
   * los reintentos. Lo fija este adaptador en su política de fallas, así que
   * distingue esa falla de las demás (presupuesto, curso sin IA, etc.).
   */
  static final String PROVIDER_FAILURE_MESSAGE = "Fallo al invocar el modelo del generador";

  /** Qué modelo atiende cada función. */
  private final FunctionModelConfigRepository configs;
  /** Despliegues de modelo. */
  private final ModelDeploymentRepository deployments;
  /** Puerto runtime del proveedor. */
  private final ModelInvocationPort adapter;
  /** Decorador común de toda llamada a un proveedor. */
  private final GatewayExecutor executor;
  /** Espera máxima por llamada. */
  private final Duration timeout;
  /** Key personal del docente que pide; sin ella, siempre la asignación global. */
  private FunctionAvailabilityResolver availability = FunctionAvailabilityResolver.ORGANIZATION_ONLY;
  /** Qué hace la llamada con la política: cortar, respaldar, reservar. */
  private PolicyRouting policyRouting = PolicyRouting.NONE;

  /**
   * Crea el adaptador con la espera máxima por defecto.
   * @param configsParam modelo asignado por función
   * @param deploymentsParam despliegues de modelo
   * @param adapterParam puerto runtime del proveedor
   * @param executorParam decorador del AI Gateway
   */
  public GatewayQuestionModel(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      ModelInvocationPort adapterParam,
      GatewayExecutor executorParam) {
    this(configsParam, deploymentsParam, adapterParam, executorParam, DEFAULT_TIMEOUT);
  }

  /**
   * Crea el adaptador.
   * @param configsParam modelo asignado por función
   * @param deploymentsParam despliegues de modelo
   * @param adapterParam puerto runtime del proveedor
   * @param executorParam decorador del AI Gateway
   * @param timeoutParam espera máxima por llamada
   */
  public GatewayQuestionModel(
      FunctionModelConfigRepository configsParam,
      ModelDeploymentRepository deploymentsParam,
      ModelInvocationPort adapterParam,
      GatewayExecutor executorParam,
      Duration timeoutParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.adapter = adapterParam;
    this.executor = executorParam;
    this.timeout = timeoutParam;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException si la función no tiene modelo asignado, está
   *     deshabilitada o el despliegue ya no existe
   * @throws QuestionModelFailureException si el proveedor falló después de
   *     los reintentos del AI Gateway
   */
  @Override
  public ModelInvocationResult ask(String systemPrompt, String userPrompt) {
    // Decisión del 2026-10-21: si el docente que pidió la generación activó su
    // key personal en el curso, sale con esa; si falla, error explicado, sin
    // caer a la del sistema.
    var courseCohortId = AiCallScope.current().courseCohortId();
    var query = FunctionAvailabilityResolver.query(ModelFunction.GENERATOR, PersonalKeyUse.GENERATOR,
        () -> (courseCohortId == null
                ? configs.find(ModelFunction.GENERATOR)
                : configs.find(ModelFunction.GENERATOR, courseCohortId))
            .map(FunctionModelConfigRepository.Config::toConfiguration));
    var decision = policyRouting.decideIfActive(query);
    var personal = decision == null ? availability.personal(query).orElse(null) : decision.personalOrNull();
    if (personal != null) {
      var viaKey = personalAnswer(decision, personal, systemPrompt, userPrompt);
      if (viaKey.isPresent()) {
        return viaKey.get();
      }
    }
    return organizationAnswer(decision, query, systemPrompt, userPrompt);
  }

  // Sin respaldo habilitado (el default del generador) la falla de la key
  // sale explicada; con respaldo, salvo timeout, sigue la organización.
  private Optional<ModelInvocationResult> personalAnswer(
      FunctionAvailabilityResolver.Decision decision, ModelCandidate personal, String systemPrompt,
      String userPrompt) {
    try {
      return Optional.of(FunctionPolicyContext.underPersonal(
          () -> run(personal.deployment(), personal.credentialId(), systemPrompt, userPrompt)));
    } catch (RuntimeException e) {
      if (decision == null || !policyRouting.fallsBack(decision) || uncertain(e)) {
        throw new PersonalKeyFailureException(e);
      }
      return Optional.empty();
    }
  }

  private ModelInvocationResult organizationAnswer(FunctionAvailabilityResolver.Decision decision,
      FunctionAvailabilityResolver.Query query, String systemPrompt, String userPrompt) {
    var config = availability.organization(query).configOrThrow(
        "La función generator no tiene modelo asignado", "La función generator está deshabilitada",
        IllegalStateException::new);
    var deployment =
        deployments
            .byId(config.modelDeploymentId())
            .orElseThrow(
                () -> new IllegalStateException("El despliegue asignado a generator ya no existe"));
    try {
      return policyRouting.organization(decision,
          () -> run(deployment, deployments.credentialOf(deployment.id()).orElse(null), systemPrompt, userPrompt),
          policyRouting::costOf);
    } catch (IllegalStateException e) {
      if (PROVIDER_FAILURE_MESSAGE.equals(e.getMessage())) {
        throw new QuestionModelFailureException(PROVIDER_FAILURE_MESSAGE, e);
      }
      throw e;
    }
  }

  // Un timeout o un resultado incierto no se reintentan: el proveedor pudo cobrar.
  private static boolean uncertain(RuntimeException failure) {
    return failure instanceof ModelTimeoutException
        || failure instanceof InferenceOutcomeUnknownException;
  }

  /** @param personalKeysParam activaciones de la key personal del docente
   * @return este mismo adaptador, que la consulta antes de la asignación global */
  public GatewayQuestionModel withPersonalKeys(PersonalKeyRouting personalKeysParam) {
    this.availability = new FunctionAvailabilityResolver(personalKeysParam);
    this.policyRouting = new PolicyRouting(availability);
    return this;
  }

  private ModelInvocationResult run(
      ModelDeploymentSummary deployment, UUID credentialId, String systemPrompt, String userPrompt) {
    var invocation =
        new ResolvedModelInvocation(
            new ModelInvocationRequest(
                ModelFunction.GENERATOR, systemPrompt, userPrompt, timeout, deployment.modelId()),
            deployment);
    int estimatedIn =
        GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    var spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(
                ModelFunction.GENERATOR,
                deployment.provider() == null ? "" : deployment.provider().toLowerCase(Locale.ROOT),
                deployment.modelId(),
                credentialId),
            new GatewayExecutor.Execution<>(
                estimatedIn,
                timeout,
                new GatewayExecutor.Callbacks<>(
                    () -> adapter.invoke(invocation),
                    result ->
                        new int[] {
                          result.inputTokens() != null ? result.inputTokens() : estimatedIn,
                          result.outputTokens() != null
                              ? result.outputTokens()
                              : GatewayUsageLog.estimateTokens(result.text())
                        },
                    GatewayQuestionModel::requireText)),
            new GatewayExecutor.FailurePolicy(
                "El modelo del generador superó el timeout de " + timeout.toMillis() + "ms",
                PROVIDER_FAILURE_MESSAGE,
                ModelTimeoutException::new,
                true),
            AiCallScope.current());
    return executor.run(spec);
  }

  /** El contenido de cada pregunta lo valida el generador; acá solo se exige texto.
   * @param result respuesta cruda del modelo */
  private static void requireText(ModelInvocationResult result) {
    if (result.text() == null || result.text().isBlank()) {
      throw new InvalidModelResponseException("La respuesta del modelo llegó vacía");
    }
  }
}
