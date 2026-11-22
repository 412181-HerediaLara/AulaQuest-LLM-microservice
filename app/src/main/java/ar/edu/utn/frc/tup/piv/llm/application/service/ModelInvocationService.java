package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionFallbackPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.FallbackInvocationExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayFailureSignal;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingAuditTrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorOperation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.PolicyRouting;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelResponseSchema;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TruncatedModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** El caso de uso de `LLM-S01-H10` y `LLM-EP02-H02`: resuelve la función
 * contra {@link FunctionModelAssignmentPort} y su despliegue persistido, y lo
 * invoca con el {@link ModelInvocationPort} runtime a través del
 * {@link GatewayExecutor} (presupuesto, breaker, timeout, reintentos, registro
 * de uso), validando la respuesta contra el schema. Permite alternar
 * proveedores en runtime sin redespliegue (CA2). */
@Service
public class ModelInvocationService {
  /** Prefijo para mensajes de configuración ligados a una función. */
  private static final String FUNCTION_LABEL_PREFIX = "La función ";
  /** Estado de un despliegue que puede responder. */
  private static final String CERTIFIED_STATE = "ENABLED";
  /** Sufijo del motivo cuando la función no tiene modelo asignado. */
  private static final String NOT_ASSIGNED_SUFFIX = " no tiene modelo asignado";
  /** Sufijo del motivo cuando la organización deshabilitó la función. */
  private static final String DISABLED_SUFFIX = " está deshabilitada";
  /** Cantidad de puertos runtime esperada en producción. */
  private static final int EXPECTED_RUNTIME_ADAPTERS = 1;
  /** Diagnóstico técnico sin causas, prompts, respuestas ni credenciales. */
  private static final Logger LOG = LoggerFactory.getLogger(ModelInvocationService.class);

  /** Compuerta por función: modo de la organización y dependencia del
   * moderador. */
  private FunctionGateCheck functionGate = FunctionGateCheck.NONE;
  /** Configuración de qué modelo atiende cada función de IA. */
  private final FunctionModelAssignmentPort configs;
  /** Repositorio de deployments, de donde se toma proveedor y modelo. */
  private final ModelDeploymentPort deployments;
  /** Puerto runtime único; el proveedor concreto se selecciona en
   * {@code ProviderRegistry}. */
  private final ModelInvocationPort adapter;
  /** Decorador de presupuesto/breaker/timeout/reintentos/uso del AI Gateway. */
  private final GatewayExecutor executor;
  /** Dependencias opcionales del recorrido TUTOR. */
  private final Optional<TutorRoutingDependencies> tutorRouting;
  /** Fallbacks for non-TUTOR functions. */
  private final Optional<FallbackInvocationExecutor> fallbackExecutor;
  /** Key de cada llamada, elección del curso y precarga (HU 10086, 10088,
   * 10113). */
  private final CourseKeyRouting keys;
  /** Prueba aparte de un candidato TUTOR que vuelve después de fallar. */
  private final TutorPrimaryProbe primaryProbe;
  /** Qué key personal y modelo de la organización rigen cada función. */
  private FunctionAvailabilityResolver availability = FunctionAvailabilityResolver.none();
  /** Key personal que un docente activó para otras funciones del curso. */
  private PersonalKeyAttempt personalFunction = PersonalKeyAttempt.NONE;
  /** Qué hace cada llamada con la política: cortar, respaldar, reservar. */
  private PolicyRouting policyRouting = PolicyRouting.NONE;
  /** Elige el candidato real del sistema para fijarlo en un turno. */
  private final SystemCandidatePicker systemPicker;
  /** Revisiones de key, para informar con qué alcance salió una llamada del
   * asistente. */
  private ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayTargetRevision revisions;

  /** @param configsParam configuración de qué modelo atiende cada función
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adaptersParam adaptadores de invocación disponibles, uno
   * @param executorParam decorador del AI Gateway
   * @param routingParam selección, elegibilidad y observabilidad TUTOR
   * @param fallbacksParam optional repository for configured function fallbacks
   */
  @org.springframework.beans.factory.annotation.Autowired
  public ModelInvocationService(
      FunctionModelAssignmentPort configsParam,
      ModelDeploymentPort deploymentsParam,
      List<ModelInvocationPort> adaptersParam,
      GatewayExecutor executorParam,
      Optional<TutorRoutingDependencies> routingParam,
      Optional<FunctionFallbackPort> fallbacksParam) {
    this.configs = Objects.requireNonNull(configsParam, "configsParam");
    this.deployments = Objects.requireNonNull(deploymentsParam, "deploymentsParam");
    this.adapter = singleRuntimeAdapter(adaptersParam);
    this.executor = Objects.requireNonNull(executorParam, "executorParam");
    this.tutorRouting = Objects.requireNonNull(routingParam, "routingParam")
        .map(ModelInvocationService::requireCompleteRouting);
    this.fallbackExecutor = Objects.requireNonNull(fallbacksParam, "fallbacksParam")
        .map(fallbacks -> new FallbackInvocationExecutor(
            this.deployments, this.adapter, this.executor, fallbacks));
    this.keys = new CourseKeyRouting(this.configs, this.deployments,
        this.tutorRouting.map(TutorRoutingDependencies::chains),
        this.tutorRouting.map(TutorRoutingDependencies::prefetch));
    this.primaryProbe = new TutorPrimaryProbe(this.executor, this.keys::credentialOf);
    this.systemPicker = new SystemCandidatePicker(this.tutorRouting, this.keys);
  }

  /** @param function función de IA
   * @param systemPrompt prompt de sistema
   * @param userPrompt prompt de usuario
   * @param timeout timeout de invocación
   * @return resultado ya validado
   * @throws IllegalStateException si no hay modelo */
  public ModelInvocationResult invoke(
      ModelFunction function, String systemPrompt, String userPrompt, Duration timeout) {
    return invokeInternal(function, systemPrompt, userPrompt, timeout, InvocationExtras.NONE, null);
  }

  /**
   * Injects the function gate when one is configured.
   *
   * @param gate admission gate for configurable functions
   */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setFunctionGate(FunctionGate gate) {
    this.functionGate = new FunctionGateCheck(gate);
  }

  /** @param personalKeysParam activaciones de la key personal por curso */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setPersonalKeys(PersonalKeyRouting personalKeysParam) {
    this.availability = new FunctionAvailabilityResolver(personalKeysParam);
    this.personalFunction = new PersonalKeyAttempt(personalKeysParam);
    this.policyRouting = new PolicyRouting(availability);
  }

  /** @param revisionsParam revisiones de key, para leer el breaker real del
   * principal */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setTargetRevisions(
      ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayTargetRevision revisionsParam) {
    primaryProbe.useRevisions(revisionsParam);
    this.revisions = revisionsParam;
  }

  /** @param function etapa de una operación del tutor
   * @return si esa etapa saldría primero con una key personal; no sustituye
   *     la revalidación del despacho */
  boolean hasPersonalKey(ModelFunction function) {
    return availability.hasPersonal(function);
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
    return invokeInternal(function, systemPrompt, userPrompt, timeout,
        new InvocationExtras(expectedScoreKeys, null, null), null);
  }

  /** Prompts de una invocación.
   * @param system prompt de sistema
   * @param user prompt de usuario, siempre dato */
  public record Prompts(String system, String user) { }

  // Con los settings del perfil de evaluación (razonamiento, tope de salida,
  // temperatura, semilla), por el AI Gateway: presupuesto, ai_call_log y
  // breaker. La respuesta es la del formato del equipo.
  /** @param function función de IA
   * @param prompts prompts de sistema y de usuario
   * @param settings settings de inferencia explícitos
   * @param timeout timeout de la llamada
   * @param expectedScoreKeys claves de la rúbrica
   * @return resultado validado */
  public ModelInvocationResult invokeWithSettings(
      ModelFunction function, Prompts prompts, InferenceSettings settings, Duration timeout,
      List<String> expectedScoreKeys) {
    return invokeWithSettings(function, prompts, new ProfileSettings(settings, null), timeout, expectedScoreKeys);
  }

  /** Settings del perfil certificado y, para otro modelo, los por defecto.
   * @param certified settings del perfil certificado
   * @param defaults settings por defecto, o nulo
   * @param deploymentId despliegue que certificó la calibración y que responde la
   *     llamada en lugar del asignado a la función; nulo: el asignado */
  public record ProfileSettings(InferenceSettings certified, InferenceSettings defaults, java.util.UUID deploymentId) {
    /** Sin despliegue fijo: responde el asignado a la función.
     * @param certifiedParam settings del perfil certificado
     * @param defaultsParam settings por defecto, o nulo */
    public ProfileSettings(InferenceSettings certifiedParam, InferenceSettings defaultsParam) {
      this(certifiedParam, defaultsParam, null);
    }
  }

  // Los settings del perfil certificado valen para el modelo certificado. Si
  // la llamada sale por la key personal del docente con otro modelo, se aplican
  // los `defaultSettings` (el perfil por defecto de la configuración), con su
  // propia versión de política para que quede marcado en el registro de la llamada.
  /** @param function función de IA
   * @param prompts prompts de sistema y de usuario
   * @param settings perfil certificado y el por defecto para otro modelo
   * @param timeout timeout de la llamada
   * @param expectedScoreKeys claves de la rúbrica
   * @return resultado validado */
  public ModelInvocationResult invokeWithSettings(
      ModelFunction function, Prompts prompts, ProfileSettings settings, Duration timeout,
      List<String> expectedScoreKeys) {
    Objects.requireNonNull(settings, "settings");
    return invokeInternal(function, prompts.system(), prompts.user(), timeout,
        InvocationExtras.withProfile(expectedScoreKeys, Objects.requireNonNull(settings.certified(), "settings"),
            settings.defaults()).pinnedTo(settings.deploymentId()), null);
  }

  /** @param function función de IA solicitada
   * @param systemPrompt instrucciones del sistema
   * @param userPrompt contenido del usuario
   * @param timeout tiempo máximo de espera
   * @param question pregunta de decisión tipada que viaja al proveedor
   * @return resultado de la invocación de decisión */
  public ModelInvocationResult invokeDecision(
      ModelFunction function,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      DecisionQuestion question) {
    return invokeInternal(function, systemPrompt, userPrompt, timeout,
        new InvocationExtras(null, null, question), null);
  }

  /** @param function función a invocar
   * @param systemPrompt instrucciones de sistema
   * @param userPrompt entrada de usuario
   * @param timeout plazo de invocación
   * @param options validación estructurada del evaluador
   * @return resultado validado */
  public ModelInvocationResult invokeEvaluator(
      ModelFunction function, String systemPrompt, String userPrompt, Duration timeout,
      EvaluatorInvocationOptions options) {
    return GatewayPhysicalScope.operation(() -> invokeEvaluatorScoped(function, systemPrompt, userPrompt, timeout, options));
  }

  private ModelInvocationResult invokeEvaluatorScoped(ModelFunction function, String systemPrompt, String userPrompt,
      Duration timeout, EvaluatorInvocationOptions options) {
    if (function != ModelFunction.EVALUATOR) {
      return invoke(function, systemPrompt, userPrompt, timeout, options.expectedScoreKeys());
    }
    var deployment = resolveEnabledDeployment(function);
    return invokeWithFallback(function, deployment, systemPrompt, userPrompt, timeout,
        options.expectedScoreKeys(), new InvocationOptions(
            options.expectedProfileHash(), null, options.requireExplanation()));
  }

  /** Structured requirements for an evaluator model response.
   * @param expectedScoreKeys expected rubric dimensions
   * @param expectedProfileHash immutable effective profile identity
   * @param requireExplanation whether evaluator metadata is mandatory
   */
  public record EvaluatorInvocationOptions(
      List<String> expectedScoreKeys, String expectedProfileHash, boolean requireExplanation) { }

  private ModelDeploymentSummary resolveEnabledDeployment(
      ModelFunction function) {
    var config = requireEnabledConfig(function);
    return deployments.byId(config.modelDeploymentId()).orElseThrow(
        () -> configurationFailure(function, "No hay deployment para " + name(function)));
  }

  private FunctionModelConfiguration requireEnabledConfig(ModelFunction function) {
    String label = FUNCTION_LABEL_PREFIX + name(function);
    return availability.organization(
        FunctionAvailabilityResolver.query(function, null, () -> configurationFor(function)))
        .configOrThrow(label + NOT_ASSIGNED_SUFFIX, label + DISABLED_SUFFIX,
            message -> configurationFailure(function, message));
  }

  // El despliegue que certificó la calibración. Si ya no existe o no está
  // habilitado no se cae a otro: la llamada falla.
  private ModelDeploymentSummary certifiedDeployment(ModelFunction function, java.util.UUID deploymentId) {
    return deployments.byId(deploymentId)
        .filter(found -> CERTIFIED_STATE.equals(found.state()))
        .orElseThrow(() -> new ModelUnavailableException(
            "El despliegue certificado para " + name(function) + " no está disponible"));
  }

  // Solo la key personal: no consulta la configuración de la organización.
  private static FunctionAvailabilityResolver.Query personalQuery(ModelFunction function, PersonalKeyUse use) {
    return FunctionAvailabilityResolver.query(function, use, Optional::empty);
  }

  // Key personal elegida por el resolver; si falla, sigue el sistema.
  private <T> Optional<T> attemptPersonal(ModelFunction function, PersonalKeyAttempt.Call<T> call) {
    return personalUse(function).flatMap(use -> availability.personal(personalQuery(function, use))
        .flatMap(candidate -> personalFunction.attempt(candidate, use, call)));
  }

  // ADR-027: la configuración del curso; si no la personalizó, la global.
  private Optional<FunctionModelConfiguration> configurationFor(ModelFunction function) {
    var course = AiCallScope.current().courseCohortId();
    return course == null ? configs.findConfiguration(function)
        : configs.findConfiguration(function, course).or(() -> configs.findConfiguration(function));
  }

  private ModelInvocationResult invokeWithFallback(
      ModelFunction function, ModelDeploymentSummary deployment,
      String systemPrompt, String userPrompt, Duration timeout, List<String> expectedScoreKeys,
      InvocationOptions options) {
    if (globalFallbacks(function)) {
      ModelInvocationResult result = fallbackExecutor.orElseThrow().invokeWithFallback(
          new FallbackInvocationExecutor.InvocationInput(
              function, deployment, systemPrompt, timeout, userPrompt, expectedScoreKeys),
          new FallbackInvocationExecutor.EvaluatorValidation(
              options.profileHash(), options.requireExplanation()));
      return withDeployment(function, result, result.deploymentId() == null
          ? deployment.id() : result.deploymentId(), options.profileHash());
    }
    String providerKey = deployment.provider() == null ? ""
        : deployment.provider().toLowerCase(Locale.ROOT);
    var invocation = new ResolvedModelInvocation(
        new ModelInvocationRequest(function, systemPrompt, userPrompt, timeout, deployment.modelId()),
        deployment);
    int estimatedIn = GatewayUsageLog.estimateTokens(systemPrompt)
        + GatewayUsageLog.estimateTokens(userPrompt);
    var schema = expectedScoreKeys == null ? new ModelResponseSchema()
        : ModelResponseSchema.structuredScores(expectedScoreKeys, options.profileHash(),
            options.requireExplanation());
    var spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(function, providerKey, deployment.modelId(), keys.credentialOf(deployment)),
        new GatewayExecutor.Execution<>(estimatedIn, timeout,
            new GatewayExecutor.Callbacks<>(
                () -> normalized(function, adapter.invoke(invocation), schema),
                result -> ConversationInvocations.usageOf(result, estimatedIn), result -> validated(function, result, schema))),
        new GatewayExecutor.FailurePolicy(
            "El adaptador de " + name(function) + " superó el timeout de " + timeout.toMillis() + "ms",
            "Fallo al invocar el modelo de " + name(function), ModelTimeoutException::new,
            !function.tutorProfile()));
    return withDeployment(function, executor.run(spec), deployment.id(), options.profileHash());
  }

  // HU 10113 (ADR-027): si el curso eligió el modelo, una falla no cae a
  // los respaldos globales; el TUTOR tiene su propia cadena del curso.
  private boolean globalFallbacks(ModelFunction function) {
    return fallbackExecutor.isPresent()
        && !function.tutorProfile()
        && function != ModelFunction.AUTHORING
        && function != ModelFunction.AGENT
        && !keys.courseChose(function);
  }

  private record InvocationOptions(String profileHash, TutorOperation operation,
      boolean requireExplanation) { }

  // Opciones accesorias de la invocación interna: claves de rúbrica esperadas,
  // tope de salida, pregunta de decisión, si va solo con la key del sistema,
  // conversación con roles nativos y settings de inferencia explícitos del
  // perfil de evaluación (todos null salvo lo que la llamada necesite).
  // `//` y no Javadoc: PMD CommentSize.
  record InvocationExtras(
      List<String> expectedScoreKeys,
      Integer outputCapOverride,
      DecisionQuestion decision,
      boolean systemKeyOnly,
      AssistantConversation conversation,
      InferenceSettings inference,
      InferenceSettings defaultInference,
      java.util.UUID pinnedDeploymentId) {
    /** Instancia vacía por defecto. */
    static final InvocationExtras NONE = new InvocationExtras(null, null, null);

    /** Con los settings de inferencia del perfil de evaluación, que la
     * respuesta del equipo valida con su propio esquema.
     * @param keysParam claves de rúbrica esperadas
     * @param inferenceParam settings explícitos */
    InvocationExtras(List<String> keysParam, InferenceSettings inferenceParam) {
      this(keysParam, null, null, false, null, inferenceParam, null, null);
    }

    /** Con el despliegue que certificó la calibración, que responde en lugar
     * del asignado a la función.
     * @param deploymentId despliegue fijo, o {@code null} para el asignado
     * @return los mismos extras con el despliegue fijo */
    InvocationExtras pinnedTo(java.util.UUID deploymentId) {
      return new InvocationExtras(expectedScoreKeys, outputCapOverride, decision, systemKeyOnly, conversation,
          inference, defaultInference, deploymentId);
    }

    /** Con los settings por defecto para un modelo que no es el certificado.
     * @param keysParam claves de rúbrica esperadas
     * @param inferenceParam settings del perfil certificado
     * @param defaultParam settings por defecto, o {@code null}
     * @return los extras de una llamada con perfil */
    static InvocationExtras withProfile(
        List<String> keysParam, InferenceSettings inferenceParam, InferenceSettings defaultParam) {
      return new InvocationExtras(keysParam, null, null, false, null, inferenceParam, defaultParam, null);
    }

    /** Sin settings explícitos.
     * @param keysParam claves de rúbrica esperadas, o {@code null}
     * @param capParam tope de tokens de salida, o {@code null}
     * @param decisionParam pregunta de decisión tipada, o {@code null}
     * @param systemKeyOnlyParam si va siempre con la key del sistema
     * @param conversationParam conversación con roles nativos, o {@code null} */
    InvocationExtras(List<String> keysParam, Integer capParam, DecisionQuestion decisionParam,
        boolean systemKeyOnlyParam, AssistantConversation conversationParam) {
      this(keysParam, capParam, decisionParam, systemKeyOnlyParam, conversationParam, null, null, null);
    }

    /** Con la key personal cuando el uso la admite.
     * @param keysParam claves de rúbrica esperadas, o {@code null}
     * @param capParam tope de tokens de salida, o {@code null}
     * @param decisionParam pregunta de decisión tipada, o {@code null} */
    InvocationExtras(List<String> keysParam, Integer capParam, DecisionQuestion decisionParam) {
      this(keysParam, capParam, decisionParam, false, null);
    }

    /** Extras for a request that keeps the key-routing flag.
     * @param keysParam claves de rúbrica esperadas, o {@code null}
     * @param capParam tope de tokens de salida, o {@code null}
     * @param decisionParam pregunta de decisión tipada, o {@code null}
     * @param systemKeyOnlyParam si va siempre con la key del sistema */
    InvocationExtras(List<String> keysParam, Integer capParam, DecisionQuestion decisionParam,
        boolean systemKeyOnlyParam) {
      this(keysParam, capParam, decisionParam, systemKeyOnlyParam, null);
    }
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
    return invokeInternal(function, systemPrompt, userPrompt, timeout, InvocationExtras.NONE, actor);
  }

  // El chat del agente con cada alumno sale por ahora con la key del sistema:
  // no prueba la key personal del docente aunque el curso la tenga activa.
  /** @param function función solicitada
   * @param systemPrompt instrucciones del sistema
   * @param userPrompt contenido del usuario
   * @param timeout plazo de la invocación
   * @param actor identidad y correlación existentes
   * @return resultado validado */
  public ModelInvocationResult invokeWithSystemKey(
      ModelFunction function,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      CallerIdentity actor) {
    return invokeInternal(function, systemPrompt, userPrompt, timeout,
        new InvocationExtras(null, null, null, true), actor);
  }

  /** @param systemPrompt instrucciones del sistema
   * @param userPrompt contenido del usuario
   * @param timeout plazo de la invocación
   * @param outputCapOverride tope de salida propio, o {@code null}
   * @param actor identidad y correlación existentes
   * @return resultado validado */
  public ModelInvocationResult invokeTutorWithActor(
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      Integer outputCapOverride,
      CallerIdentity actor) {
    return invokeInternal(ModelFunction.TUTOR, systemPrompt, userPrompt, timeout,
        new InvocationExtras(null, outputCapOverride, null), actor);
  }

  /** @param function TUTOR or CODE_AGENT, selects the chain
   * @param conversation messages with roles and tools
   * @param timeout deadline of the step
   * @param outputCapOverride output token cap, or {@code null}
   * @param actor caller
   * @return the answer with its tool calls; fails if not a TUTOR profile */
  public ModelInvocationResult invokeAssistant(ModelFunction function,
      AssistantConversation conversation, Duration timeout, Integer outputCapOverride, CallerIdentity actor) {
    Objects.requireNonNull(function, "function");
    if (!function.tutorProfile()) {
      throw new IllegalArgumentException("El asistente solo corre con funciones de perfil TUTOR");
    }
    return invokeInternal(function, ConversationInvocations.systemText(conversation),
        conversation.lastUserText(), timeout,
        new InvocationExtras(null, outputCapOverride, null, function != ModelFunction.CODE_AGENT, conversation), actor);
  }

  // Un paso del asistente con la key de un alumno y el modelo que fijó el
  // curso: un solo intento, sin cadena ni respaldo del sistema, fuera de los
  // créditos.
  /** @param function TUTOR or CODE_AGENT
   * @param conversation messages with roles and tools
   * @param limits deadline and output cap of the step
   * @param actor caller
   * @param student key del alumno y despliegue que fija el modelo
   * @return the answer with its tool calls */
  public ModelInvocationResult invokeAssistantWithStudentKey(ModelFunction function,
      AssistantConversation conversation, StepLimits limits, CallerIdentity actor, StudentCall student) {
    Objects.requireNonNull(function, "function");
    if (!function.tutorProfile()) {
      throw new IllegalArgumentException("El asistente solo corre con funciones de perfil TUTOR");
    }
    return GatewayPhysicalScope.operation(() -> invokeStudentScoped(new TutorRequest(function,
        ConversationInvocations.systemText(conversation), conversation.lastUserText(), limits.timeout(), null,
        limits.outputCapOverride(), conversation), student, actor));
  }

  // Plazo y tope de salida de un paso del asistente. outputCapOverride es
  // null cuando rige el tope del modelo.
  public record StepLimits(Duration timeout, Integer outputCapOverride) { }

  /** @param credentialId credencial con la que sale la llamada
   * @param deploymentId despliegue cuyo modelo fija la llamada */
  public record StudentCall(java.util.UUID credentialId, java.util.UUID deploymentId) { }

  /** @param system instrucciones del sistema
   * @param user pedido del usuario
   * @param timeout plazo de la invocación */
  public record AgentPrompt(String system, String user, Duration timeout) { }

  // El cuaderno con la key del alumno y el modelo que el curso ya usa: un solo
  // intento, sin key del docente ni respaldo del sistema y fuera de los
  // créditos. El alcance STUDENT deja ai_call_log como gasto del alumno.
  /** @param function función que sale (AGENT)
   * @param prompt instrucciones, pedido y plazo
   * @param student key del alumno y despliegue que fija el modelo
   * @return la respuesta validada */
  public ModelInvocationResult invokeAgentWithStudentKey(ModelFunction function, AgentPrompt prompt,
      StudentCall student) {
    Objects.requireNonNull(student, "student");
    policyRouting.requireNotOff(personalQuery(function, PersonalKeyUse.AGENT));
    return GatewayPhysicalScope.operation(() -> AiCallScope.withCredentialScope(
        StudentKeyRouting.Scope.STUDENT.name(), () -> {
          var deployment = deployments.byId(student.deploymentId()).orElseThrow(
              () -> configurationFailure(function, "El modelo que fijó el curso ya no existe"));
          return invokePersonal(function, new ModelCandidateChainPort.ModelCandidate(0, deployment,
              student.credentialId()), prompt.system(), prompt.user(), prompt.timeout(), InvocationExtras.NONE);
        }));
  }

  /** Credencial, despliegue y modelo reales con los que el sistema atiende un
   * turno.
   * @param credentialId credencial del despliegue
   * @param deploymentId despliegue elegido
   * @param provider proveedor del despliegue
   * @param modelId modelo del despliegue */
  public record SystemPick(java.util.UUID credentialId, java.util.UUID deploymentId, String provider,
      String modelId) { }

  /** Elige el primer candidato elegible de la cadena de la función, para
   * fijarlo en un turno. No llama a ningún modelo.
   * @param function TUTOR or CODE_AGENT
   * @return el candidato, o vacío si no hay cadena habilitada con un
   *     candidato elegible */
  public Optional<SystemPick> pickSystem(ModelFunction function) {
    return systemPicker.pick(function, availability);
  }

  // Un paso del asistente con la credencial, el despliegue y el modelo que el
  // sistema fijó para el turno: un solo intento, sin cambiar de candidato
  // dentro del turno.
  /** @param function TUTOR or CODE_AGENT
   * @param conversation messages with roles and tools
   * @param limits deadline and output cap of the step
   * @param actor caller
   * @param pinned credencial y despliegue fijados
   * @return the answer with its tool calls */
  public ModelInvocationResult invokeAssistantPinned(ModelFunction function,
      AssistantConversation conversation, StepLimits limits, CallerIdentity actor, StudentCall pinned) {
    Objects.requireNonNull(function, "function");
    if (!function.tutorProfile()) {
      throw new IllegalArgumentException("El asistente solo corre con funciones de perfil TUTOR");
    }
    return GatewayPhysicalScope.operation(() -> invokeFixedCandidate(new TutorRequest(function,
        ConversationInvocations.systemText(conversation), conversation.lastUserText(), limits.timeout(), null,
        limits.outputCapOverride(), conversation), pinned, actor, false));
  }

  private ModelInvocationResult invokeStudentScoped(TutorRequest request, StudentCall student,
      CallerIdentity actor) {
    return invokeFixedCandidate(request, student, actor, true);
  }

  // Un solo candidato fijo: la key del alumno (student) o la credencial del
  // sistema que el turno fijó.
  private ModelInvocationResult invokeFixedCandidate(TutorRequest request, StudentCall fixed,
      CallerIdentity actor, boolean student) {
    // El alcance se fija al invocar: si el alumno borra su key antes de que se
    // escriba ai_call_log, la fila sigue siendo STUDENT y no dinero de plataforma.
    return AiCallScope.withCredentialScope(student ? StudentKeyRouting.Scope.STUDENT.name() : null,
        () -> invokeFixedCandidateScoped(request, fixed, actor, student));
  }

  private ModelInvocationResult invokeFixedCandidateScoped(TutorRequest request, StudentCall fixed,
      CallerIdentity actor, boolean student) {
    ModelFunction function = request.function();
    functionGate.require(function, student ? FunctionGate.Source.STUDENT : FunctionGate.Source.SYSTEM);
    if (function == ModelFunction.CODE_AGENT) {
      policyRouting.requireNotOff(personalQuery(function, PersonalKeyUse.CODE_AGENT));
    }
    var deployment = deployments.byId(fixed.deploymentId()).orElseThrow(
        () -> configurationFailure(function, student ? "El modelo que fijó el curso ya no existe"
            : "El modelo que fijó el turno ya no existe"));
    var candidate = new ModelCandidateChainPort.ModelCandidate(0, deployment, fixed.credentialId());
    TutorOperation operation = executor.startTutorOperation(request.timeout());
    var trail = new RoutingAuditTrail(function);
    try {
      long started = trail.startCandidate();
      if (!operation.examineCandidate()) {
        trail.exhausted();
        throw deadlineExhausted(function, candidate, operation);
      }
      var attempt = attemptCandidate(candidate, (picked, observation) ->
          invokeTutorCandidate(picked, request, operation, observation, fixed.credentialId(), student));
      if (attempt.result() != null) {
        trail.succeeded(candidate, started, operation.recoverySucceeded());
        return attempt.result();
      }
      trail.failed(candidate, started, attempt.failure().observation(), operation.attempts() > 0);
      TutorFailureLog.failure(function, deployment, attempt.failure().observation(), operation);
      throw attempt.failure().exception();
    } finally {
      tutorRouting.orElseThrow().observability().record(trail, actor);
    }
  }

  private ModelInvocationResult invokeInternal(
      ModelFunction function,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      InvocationExtras extras,
      CallerIdentity actor) {
    InvocationExtras given = extras == null ? InvocationExtras.NONE : extras;
    // Un turno con la key del alumno marca sus controles (clasificador) para
    // que nunca salgan con la key personal del docente.
    InvocationExtras safeExtras = AiCallScope.systemKeyOnly() && !given.systemKeyOnly()
        ? new InvocationExtras(given.expectedScoreKeys(), given.outputCapOverride(), given.decision(), true,
            given.conversation())
        : given;
    return GatewayPhysicalScope.operation(() ->
        invokeInternalScoped(function, systemPrompt, userPrompt, timeout, safeExtras, actor));
  }

  private void ensureTutorDeadline(
      TutorOperation operation, ModelFunction function,
      ModelDeploymentSummary deployment, String providerKey) {
    if (operation != null && !operation.examineCandidate()) {
      var facts = GatewayFailureSignal.gateway(Signal.DEADLINE_EXHAUSTED);
      var decision = new InvocationFailurePolicy().decide(function, facts.signal(), facts.failure());
      TutorFailureLog.failure(function, deployment, new GatewayExecutor.FailureObservation(facts, decision,
          operation.attempts()), operation);
      executor.recordTutorDeadlineBeforeCandidate(function, providerKey, deployment.modelId());
      throw new ModelTimeoutException("Se agotó el plazo de la operación " + function.name());
    }
  }

  private ModelInvocationResult invokeInternalScoped(
      ModelFunction function,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      InvocationExtras extras,
      CallerIdentity actor) {
    var decision = extras.systemKeyOnly() ? null : policyDecision(function);
    var personal = extras.systemKeyOnly() ? Optional.<ModelInvocationResult>empty()
        : personal(decision, function, candidate -> invokePersonal(function, candidate, systemPrompt, userPrompt,
            timeout, extras));
    if (personal.isPresent()) {
      return personal.get();
    }
    if (decision != null) {
      policyRouting.requireFallback(decision);
    }
    if (usesTutorChain(function)) {
      return invokeTutor(new TutorRequest(function, systemPrompt, userPrompt, timeout, extras.expectedScoreKeys(),
          extras.outputCapOverride(), extras.conversation()), extras.systemKeyOnly(), actor);
    }
    if (decision == null) {
      return invokeOrganization(function, systemPrompt, userPrompt, timeout, extras);
    }
    return policyRouting.organization(decision,
        () -> invokeOrganization(function, systemPrompt, userPrompt, timeout, extras), policyRouting::costOf);
  }

  // Sin política, la key del docente como siempre; con ella, la elegida.
  private Optional<ModelInvocationResult> personal(FunctionAvailabilityResolver.Decision decision,
      ModelFunction function, PersonalKeyAttempt.Call<ModelInvocationResult> call) {
    if (decision == null) {
      return attemptPersonal(function, call);
    }
    return personalUse(function).flatMap(use -> policyRouting.personal(decision, use, personalFunction, call));
  }

  /** Checks the tutor policy before any paid preparation for the turn. */
  void requireTutorPolicy() {
    if (!policyRouting.active()) {
      return;
    }
    if (!usesTutorChain(ModelFunction.TUTOR)) {
      policyDecision(ModelFunction.TUTOR);
      return;
    }
    var routing = tutorRouting.orElseThrow();
    var course = AiCallScope.current().courseCohortId();
    var courseChain = course == null ? null : routing.chains().loadRuntime(ModelFunction.TUTOR, course);
    var chain = courseChain != null ? courseChain : routing.chains().loadRuntime(ModelFunction.TUTOR);
    policyRouting.decide(FunctionAvailabilityResolver.tutorQuery(() -> chain));
  }

  private boolean usesTutorChain(ModelFunction function) {
    return function.tutorProfile() && tutorRouting.isPresent();
  }

  // Con política activa se decide acá; el tutor con cadena decide en su camino.
  private FunctionAvailabilityResolver.Decision policyDecision(ModelFunction function) {
    if (!policyRouting.active() || usesTutorChain(function)) {
      return null;
    }
    return policyRouting.decide(FunctionAvailabilityResolver.query(function, personalUse(function).orElse(null),
        () -> configurationFor(function)));
  }

  private ModelInvocationResult invokeOrganization(ModelFunction function, String systemPrompt, String userPrompt,
      Duration timeout, InvocationExtras extras) {
    TutorOperation operation = startOperation(function, timeout);
    var config = requireEnabledConfig(function);

    // Desde la V26, proveedor y modelo salen del despliegue asignado, salvo que la
    // calibración que rige haya certificado otro: ese responde y nunca el asignado.
    var deployment = extras.pinnedDeploymentId() == null
        ? deployments.byId(config.modelDeploymentId()).orElseThrow(() -> configurationFailure(function,
            "El despliegue asignado a " + name(function) + " ya no existe"))
        : certifiedDeployment(function, extras.pinnedDeploymentId());
    String providerKey =
        deployment.provider() != null ? deployment.provider().toLowerCase(Locale.ROOT) : "";

    ensureTutorDeadline(operation, function, deployment, providerKey);

    var request =
        new ModelInvocationRequest(
            function, systemPrompt, userPrompt, timeout, deployment.modelId())
            .withDecision(extras.decision()).withConversation(extras.conversation());
    var invocation = new ResolvedModelInvocation(request, deployment, null, null,
        extras.outputCapOverride()).withInference(extras.inference());
    int estimatedIn = ConversationInvocations.estimatedInput(systemPrompt, userPrompt, extras.conversation());
    var callSchema = schemaOf(extras);
    // Un despliegue certificado no tiene respaldo: si falla, falla (no cae al global).
    if (extras.pinnedDeploymentId() == null && globalFallbacks(function)) {
      return fallbackExecutor.orElseThrow().invokeWithFallback(
          new FallbackInvocationExecutor.InvocationInput(
              function, deployment, systemPrompt, timeout, userPrompt,
              extras.expectedScoreKeys(), extras.decision(), extras.inference()));
    }
    Function<Duration, ModelInvocationResult> timedCall = operation == null ? null
        : effectiveTimeout -> normalized(function, adapter.invoke(new ResolvedModelInvocation(
            new ModelInvocationRequest(function, systemPrompt, userPrompt,
                effectiveTimeout, deployment.modelId(), false).withDecision(extras.decision())
                .withConversation(extras.conversation()),
            deployment, operation, null,
            extras.outputCapOverride())), callSchema);
    var spec = new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(function, providerKey, deployment.modelId(), keys.credentialOf(deployment)),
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
                    result -> validated(function, result, callSchema)), timedCall),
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
    return function.tutorProfile()
        ? executor.runTutor(spec, operation,
            observation -> TutorFailureLog.failure(function, deployment, observation, operation))
        : executor.run(spec);
  }

  // Con settings explícitos la respuesta es la del formato del equipo; si no,
  // la nota explicada de siempre.
  private static ModelResponseSchema schemaOf(InvocationExtras extras) {
    if (extras != null && extras.inference() != null) {
      return ModelResponseSchema.teamEnvelope();
    }
    return extras != null && extras.expectedScoreKeys() != null
        ? new ModelResponseSchema(extras.expectedScoreKeys()) : new ModelResponseSchema();
  }

  // Solo con la key personal del docente, sin caer a la del sistema (sirve con
  // la bolsa del curso agotada, que la key personal no usa).
  /** @param function función de IA
   * @param systemPrompt prompt de sistema
   * @param userPrompt prompt de usuario
   * @param timeout plazo de la invocación
   * @return la respuesta, o vacío si no hay key personal usable o falló */
  public Optional<ModelInvocationResult> invokeWithPersonalKeyOnly(
      ModelFunction function, String systemPrompt, String userPrompt, Duration timeout) {
    // Una función apagada por la organización no sirve ni con key personal.
    personalUse(function).ifPresent(use -> policyRouting.requireNotOff(personalQuery(function, use)));
    return attemptPersonal(function, candidate -> invokePersonal(function, candidate, systemPrompt, userPrompt,
        timeout, InvocationExtras.NONE));
  }

  // Llamadas que pasan por acá y admiten key personal: clasificador, generador
  // de prácticos, evaluador (mismo modelo calibrado; la calibración y el shadow
  // corren bajo PLATFORM y no entran) y la generación del @agente, que sale con
  // AGENT (TUTOR queda por las llamadas viejas, D7). El tutor tiene su cadena.
  private static Optional<PersonalKeyUse> personalUse(ModelFunction function) {
    if (AiCallScope.current().domain() == AiCallDomain.AGENT
        && (function == ModelFunction.AGENT || function == ModelFunction.TUTOR)) {
      return Optional.of(PersonalKeyUse.AGENT);
    }
    return switch (function) {
      case MODERATOR -> Optional.of(PersonalKeyUse.MODERATOR);
      case AUTHORING -> Optional.of(PersonalKeyUse.AUTHORING);
      case EVALUATOR -> Optional.of(PersonalKeyUse.EVALUATOR);
      default -> Optional.empty();
    };
  }

  // Una función que no es el tutor, con el modelo y la key personal de un
  // docente: sin operación, sin respaldos globales; si falla, sigue el sistema.
  private ModelInvocationResult invokePersonal(
      ModelFunction function,
      ModelCandidateChainPort.ModelCandidate candidate,
      String systemPrompt,
      String userPrompt,
      Duration timeout,
      InvocationExtras extras) {
    var deployment = candidate.deployment();
    String providerKey = deployment.provider() == null ? "" : deployment.provider().toLowerCase(Locale.ROOT);
    var request = new ModelInvocationRequest(
        function, systemPrompt, userPrompt, timeout, deployment.modelId())
        .withDecision(extras != null ? extras.decision() : null);
    var invocation = new ResolvedModelInvocation(
        request, deployment, null, null,
        extras != null ? extras.outputCapOverride() : null)
        .withInference(inferenceForPersonal(function, deployment, extras));
    var resolvedInvocation = StudentKeyRouting.Scope.STUDENT.name().equals(AiCallScope.credentialScope())
        ? invocation.withCredential(candidate.credentialId()) : invocation;
    int estimatedIn = GatewayUsageLog.estimateTokens(systemPrompt) + GatewayUsageLog.estimateTokens(userPrompt);
    var schema = schemaOf(extras);
    return executor.run(new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(function, providerKey, deployment.modelId(), candidate.credentialId()),
        new GatewayExecutor.Execution<>(estimatedIn, timeout,
            new GatewayExecutor.Callbacks<>(
                () -> normalized(function, adapter.invoke(resolvedInvocation), schema),
                result -> ConversationInvocations.usageOf(result, estimatedIn),
                result -> validated(function, result, schema))),
        new GatewayExecutor.FailurePolicy("El adaptador de " + name(function) + " superó el timeout de "
            + timeout.toMillis() + "ms", "Fallo al invocar el modelo de " + name(function),
            ModelTimeoutException::new, retries(function)),
        AiCallScope.current()));
  }

  // El perfil certificado es el del modelo certificado por la calibración (o,
  // sin ella, el asignado); si la key personal trae otro, no se le aplica.
  final InferenceSettings inferenceForPersonal(
      ModelFunction function, ModelDeploymentSummary deployment, InvocationExtras extras) {
    if (extras == null) {
      return null;
    }
    if (extras.inference() == null || extras.defaultInference() == null) {
      return extras.inference();
    }
    boolean assigned = extras.pinnedDeploymentId() != null
        ? deployment.id().equals(extras.pinnedDeploymentId())
        : configurationFor(function).map(config -> deployment.id().equals(config.modelDeploymentId())).orElse(false);
    if (assigned) {
      return extras.inference();
    }
    LOG.warn("La key personal responde {} con otro modelo que el certificado: se usa el perfil por defecto",
        function);
    return extras.defaultInference();
  }

  private TutorOperation startOperation(ModelFunction function, Duration timeout) {
    return function.tutorProfile() ? executor.startTutorOperation(timeout) : null;
  }

  private ModelInvocationResult invokeTutor(
      TutorRequest request, boolean systemKeyOnly, CallerIdentity actor) {
    ModelFunction function = request.function();
    keys.prefetchTutorKey(function);
    Duration timeout = request.timeout();
    TutorOperation operation = executor.startTutorOperation(timeout);
    var trail = new RoutingAuditTrail(function);
    try {
      var routing = tutorRouting.orElseThrow();
      var course = AiCallScope.current().courseCohortId();
      var courseChain = course == null ? null : routing.chains().loadRuntime(function, course);
      var chain = courseChain != null ? courseChain : routing.chains().loadRuntime(function);
      PersonalTutorAttempt.Call call = (candidate, observation) ->
          invokeTutorCandidate(candidate, request, operation, observation);
      var query = FunctionAvailabilityResolver.chainQuery(function,
          function == ModelFunction.TUTOR ? PersonalKeyUse.TUTOR : PersonalKeyUse.CODE_AGENT, () -> chain);
      // La cadena apagada corta antes que la key personal.
      var decision = systemKeyOnly ? availability.organization(query) : availability.decide(query);
      if (function == ModelFunction.CODE_AGENT
          && decision.reason() == FunctionAvailabilityResolver.Reason.REQUIRES_TEACHER_KEY) {
        throw FunctionGateCheck.teacherKeyOnly(function);
      }
      decision.requireServable().orThrow(FUNCTION_LABEL_PREFIX + name(function) + " está deshabilitada",
          message -> configurationFailure(function, message));
      if (systemKeyOnly) {
        return invokeTutorChain(function, chain, routing, operation, trail, call, timeout);
      }
      // La key personal no guarda reserva: si no responde a tiempo, el resultado
      // es incierto y no se pasa a la cadena del sistema (PersonalTutorAttempt).
      return PersonalTutorAttempt.attempt(decision.personalOrNull(), routing.eligibility(), operation, trail, call)
          .orElseGet(() -> {
            policyRouting.requireFallback(decision);
            return policyRouting.organization(decision,
                () -> invokeTutorChain(function, chain, routing, operation, trail, call, timeout), policyRouting::costOf);
          });
    } finally {
      tutorRouting.orElseThrow().observability().record(trail, actor);
    }
  }

  private ModelInvocationResult invokeTutorChain(ModelFunction function,
      ModelCandidateChainPort.RuntimeChain chain,
      TutorRoutingDependencies routing, TutorOperation operation, RoutingAuditTrail trail,
      PersonalTutorAttempt.Call call, Duration timeout) {
    var failures = new TutorFailures(function, operation, trail);
    var candidates = chain.candidates();
    // La reserva y la prueba aparte solo cuentan con uno posterior que pueda atender.
    var canAnswer = TutorPrimaryProbe.oncePerTurn(routing.eligibility()::isEligible);
    for (int index = 0; index < candidates.size(); index++) {
      var candidate = candidates.get(index);
      long candidateStarted = trail.startCandidate();
      guardCandidate(function, candidate, operation, failures, trail);
      if (!routing.eligibility().isEligible(candidate)) {
        trail.skipped(candidate, candidateStarted);
        continue;
      }
      // Solo los que todavía entran en el tope de candidatos pueden responder después.
      var reachable = candidates.subList(0,
          Math.min(candidates.size(), index + 1 + operation.candidatesLeft()));
      operation.followedByAnother(TutorPrimaryProbe.anotherAfter(reachable, index, canAnswer));
      // Un candidato que vuelve después de fallar se prueba aparte, no con la
      // pregunta del alumno, si otro posterior puede responderla.
      if (primaryProbe.replaces(function, reachable, index, canAnswer)) {
        probe(function, candidate, routing.observability(), timeout);
        trail.skipped(candidate, candidateStarted);
        continue;
      }
      var access = access(candidate);
      if (!failures.allows(access)) {
        trail.skipped(candidate, candidateStarted);
        continue;
      }
      int attemptsBefore = operation.attempts();
      var attempt = attemptCandidate(candidate, call);
      if (attempt.result() != null) {
        trail.succeeded(candidate, candidateStarted, operation.recoverySucceeded());
        return attempt.result();
      }
      trail.failed(candidate, candidateStarted, attempt.failure().observation(),
          operation.attempts() > attemptsBefore);
      failures.record(candidate, attempt.failure(), access);
    }
    trail.exhausted();
    var financial = ProviderCostScope.current();
    if (financial != null) {
      financial.requireEconomicCandidate();
    }
    failures.exhausted();
    throw new ProviderUnavailableException(
        FUNCTION_LABEL_PREFIX + name(function) + " no tiene candidato invocable");
  }

  private void probe(ModelFunction function, ModelCandidateChainPort.ModelCandidate candidate,
      RoutingObservability observability, Duration timeout) {
    primaryProbe.start(candidate, new TutorPrimaryProbe.Check(function, observability, timeout,
        (prompts, operation, observation) -> invokeTutorCandidate(candidate,
            new TutorRequest(function, prompts[0], prompts[1], timeout, null, null), operation, observation)));
  }

  private static TutorRoutingDependencies requireCompleteRouting(
      TutorRoutingDependencies routing) {
    Objects.requireNonNull(routing, "routing");
    Objects.requireNonNull(routing.chains(), "routing.chains");
    Objects.requireNonNull(routing.eligibility(), "routing.eligibility");
    Objects.requireNonNull(routing.observability(), "routing.observability");
    return routing;
  }

  private void guardCandidate(ModelFunction function,
      ModelCandidateChainPort.ModelCandidate candidate, TutorOperation operation,
      TutorFailures failures, RoutingAuditTrail trail) {
    if (failures.present() && !operation.canAttempt()) {
      failures.cannotContinue();
    }
    if (!operation.examineCandidate()) {
      trail.exhausted();
      throw deadlineExhausted(function, candidate, operation);
    }
  }

  private static InvocationFailurePolicy.Access access(ModelCandidateChainPort.ModelCandidate candidate) {
    return new InvocationFailurePolicy.Access(candidate.deployment().provider(), candidate.credentialId());
  }

  private CandidateAttempt attemptCandidate(
      ModelCandidateChainPort.ModelCandidate candidate, PersonalTutorAttempt.Call call) {
    var observation = new AtomicReference<GatewayExecutor.FailureObservation>();
    try {
      return new CandidateAttempt(call.invoke(candidate, observation), null);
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

  /** Conserva el estado necesario para decidir el avance entre candidatos
   * TUTOR. */
  private final class TutorFailures {
    /** Función del perfil TUTOR que recorre la cadena. */
    private final ModelFunction function;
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

    /** Crea el acumulador para una única operación TUTOR.
     *
     * @param functionParam función del perfil TUTOR del recorrido
     * @param operationParam operación compartida por el recorrido
     * @param trailParam auditoría del mismo recorrido */
    private TutorFailures(ModelFunction functionParam, TutorOperation operationParam,
        RoutingAuditTrail trailParam) {
      function = functionParam;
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
      TutorFailureLog.failure(function, candidate.deployment(), candidateFailure.observation(), operation);
      if (candidateFailure.observation().decision().action() == Action.STOP) {
        throw candidateFailure.exception();
      }
      failure = candidateFailure.exception();
      decision = candidateFailure.observation().decision();
      access = candidateAccess;
    }

    private void exhausted() {
      TutorFailureLog.terminal(function, "CANDIDATES_EXHAUSTED", operation.attempts());
      if (failure != null) {
        throw failure;
      }
    }

    private void cannotContinue() {
      trail.exhausted();
      String terminal = operation.remaining().isZero()
          ? "DEADLINE_EXHAUSTED" : "ATTEMPT_LIMIT_EXHAUSTED";
      TutorFailureLog.terminal(function, terminal, operation.attempts());
      throw failure;
    }
  }

  private ModelTimeoutException deadlineExhausted(ModelFunction function,
      ModelCandidateChainPort.ModelCandidate candidate, TutorOperation operation) {
    var facts = GatewayFailureSignal.gateway(Signal.DEADLINE_EXHAUSTED);
    var decision = new InvocationFailurePolicy().decide(function, facts.signal(), facts.failure());
    TutorFailureLog.failure(function, candidate.deployment(),
        new GatewayExecutor.FailureObservation(facts, decision, operation.attempts()), operation);
    executor.recordTutorDeadlineBeforeCandidate(function, candidate.deployment().provider(),
        candidate.deployment().modelId());
    return new ModelTimeoutException("Se agotó el plazo de la operación " + function.name());
  }

  private ModelInvocationResult invokeTutorCandidate(
      ModelCandidateChainPort.ModelCandidate candidate,
      TutorRequest request,
      TutorOperation operation,
      AtomicReference<GatewayExecutor.FailureObservation> observation) {
    return invokeTutorCandidate(candidate, request, operation, observation, null, false);
  }

  // Con studentCredential la llamada sale con la key del alumno en vez de la del
  // despliegue; el resto del recorrido es el mismo.
  private ModelInvocationResult invokeTutorCandidate(
      ModelCandidateChainPort.ModelCandidate candidate,
      TutorRequest request,
      TutorOperation operation,
      AtomicReference<GatewayExecutor.FailureObservation> observation,
      java.util.UUID studentCredential, boolean student) {
    var deployment = candidate.deployment();
    var function = request.function();
    var schema = request.expectedScoreKeys() == null
        ? new ModelResponseSchema() : new ModelResponseSchema(request.expectedScoreKeys());
    int estimatedIn = ConversationInvocations.estimatedInput(request.systemPrompt(), request.userPrompt(),
        request.conversation());
    Function<Duration, ModelInvocationResult> timedCall = effectiveTimeout -> normalized(function,
        adapter.invoke(new ResolvedModelInvocation(new ModelInvocationRequest(function,
            request.systemPrompt(), request.userPrompt(), effectiveTimeout, deployment.modelId(), false)
                .withConversation(request.conversation()),
            deployment, operation, null, request.outputCapOverride()).withCredential(studentCredential)), schema);
    var spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(function, deployment.provider(), deployment.modelId(),
            studentCredential != null ? studentCredential : keys.credentialOf(deployment)),
        new GatewayExecutor.Execution<>(estimatedIn, request.timeout(),
            new GatewayExecutor.Callbacks<>(
                () -> normalized(function, adapter.invoke(new ResolvedModelInvocation(
                    new ModelInvocationRequest(function, request.systemPrompt(),
                        request.userPrompt(), request.timeout(), deployment.modelId())
                        .withConversation(request.conversation()), deployment,
                    null, null, request.outputCapOverride()).withCredential(studentCredential)), schema),
                result -> ConversationInvocations.usageOf(result, estimatedIn),
                result -> ConversationInvocations.validateTutorResult(schema, result)), timedCall),
        new GatewayExecutor.FailurePolicy("El adaptador de tutor superó el timeout de "
            + request.timeout().toMillis() + "ms", "Fallo al invocar el modelo de tutor",
            ModelTimeoutException::new, false),
        AiCallScope.current());
    return scoped(executor.runTutor(spec, operation, observation::set), spec.credentialId(), student);
  }

  // El asistente informa con qué alcance de key salió la llamada (SYSTEM,
  // COURSE o STUDENT).
  private ModelInvocationResult scoped(ModelInvocationResult result, java.util.UUID credentialId,
      boolean student) {
    if (AiCallScope.current().domain() != AiCallDomain.ASSISTANT || result == null) {
      return result;
    }
    String scope = student ? "STUDENT" : revisions == null ? null : revisions.scopeLabel(credentialId);
    return scope == null ? result : result.withCredentialScope(scope);
  }

  // Pedido del tutor: instrucciones del sistema, contenido del usuario, plazo,
  // claves de la rúbrica (o null), tope de salida propio (o null) y la
  // conversación por roles nativos (o null para un único prompt).
  private record TutorRequest(
      ModelFunction function, String systemPrompt, String userPrompt, Duration timeout,
      List<String> expectedScoreKeys, Integer outputCapOverride, AssistantConversation conversation) {
    /** @param functionParam función del pedido: TUTOR, CODE_AGENT o una sonda
     * @param systemParam instrucciones del sistema
     * @param userParam contenido del usuario
     * @param timeoutParam plazo de la invocación
     * @param keysParam claves de la rúbrica, o {@code null}
     * @param capParam tope de salida, o {@code null} */
    TutorRequest(ModelFunction functionParam, String systemParam, String userParam,
        Duration timeoutParam, List<String> keysParam, Integer capParam) {
      this(functionParam, systemParam, userParam, timeoutParam, keysParam, capParam, null);
    }
  }

  private ModelUnavailableException configurationFailure(ModelFunction function, String message) {
    if (function.tutorProfile()) {
      var facts = GatewayFailureSignal.gateway(Signal.FUNCTION_UNAVAILABLE);
      var decision = new InvocationFailurePolicy().decide(function, facts.signal(), facts.failure());
      TutorFailureLog.failure(function, null, new GatewayExecutor.FailureObservation(facts, decision, 0), null);
    }
    // Sin modelo asignado o función apagada: no es una caída, se distingue.
    boolean configured = message.endsWith(NOT_ASSIGNED_SUFFIX) || message.endsWith(DISABLED_SUFFIX);
    return configured ? new ModelNotAssignedException(message) : new ModelUnavailableException(message);
  }

  /** El tutor no reintenta: el plazo del turno se usa en pasar al modelo de
   * respaldo, que responde antes que un segundo intento del mismo proveedor.
   * MODERATOR (clasificador de intención) corre dentro de ese mismo plazo.
   * @param function función de IA invocada
   * @return si el gateway puede reintentar fallas transitorias */
  private static boolean retries(ModelFunction function) {
    return FallbackInvocationExecutor.retries(function);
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
            text, result.provider(), result.model(), result.inputTokens(), result.outputTokens())
            .withCompletion(result.completion());
  }

  // Un JSON del evaluador cortado por el tope no se valida como si estuviera
  // completo: se rechaza con su propio motivo.
  private static void validated(
      ModelFunction function, ModelInvocationResult result, ModelResponseSchema callSchema) {
    TruncatedModelResponseException.rejectTruncatedEvaluator(function, result);
    callSchema.validate(function, result.text());
  }

  private static ModelInvocationResult withDeployment(
      ModelFunction function, ModelInvocationResult result, java.util.UUID deploymentId,
      String profileHash) {
    if (result == null || function != ModelFunction.EVALUATOR) {
      return result;
    }
    return ModelInvocationResult.withEvaluatorContext(result,
        new ModelInvocationResult.EvaluatorContext(deploymentId,
            profileHash, result.profileSnapshotId(), result.systemPrompt(), result.userPrompt()));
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
