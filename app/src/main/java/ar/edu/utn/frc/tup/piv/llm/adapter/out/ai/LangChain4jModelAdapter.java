package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationTeamSettings;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ResolvedDeploymentUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.DecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Implementación del puerto runtime delegada al registro Strategy de proveedores. */
@SuppressWarnings("PMD.CommentSize")
@Component
public class LangChain4jModelAdapter implements ModelInvocationPort {
  /** Campo de la configuración pública con el nombre del header de sesión que exige el host. */
  private static final String SESSION_HEADER_FIELD = "sessionHeader";

  /** Parámetros de ejecución en tiempo de corrida; el valor por defecto es 512. */
  private final ProviderRuntimeProperties runtimeProperties;

  /** Tope del agente por defecto, igual al de {@code llm.agent.max-output-tokens}. */
  private static final int DEFAULT_AGENT_MAX_OUTPUT_TOKENS = 1024;
  /** Tope del corrector de prácticos por defecto: el del evaluador, como en producción sin configurar. */
  private static final int DEFAULT_PRACTICAL_MAX_OUTPUT_TOKENS = 8192;
  /** Tope del evaluador por defecto, igual al de {@code llm.evaluation.max-output-tokens}. */
  private static final int DEFAULT_EVALUATOR_MAX_OUTPUT_TOKENS = 8192;
  /** Tope del generador por defecto de los constructores de test. */
  private static final int DEFAULT_GENERATOR_MAX_OUTPUT_TOKENS = 2048;
  /** Tope de AUTHORING por defecto, igual al de {@code llm.authoring.max-output-tokens}. */
  private static final int DEFAULT_AUTHORING_MAX_OUTPUT_TOKENS = 8192;
  /** Tope del copiloto de calibración por defecto, igual al de {@code llm.calibration-copilot.max-output-tokens}. */
  private static final int DEFAULT_COPILOT_MAX_OUTPUT_TOKENS = 2000;

  /** Topes de tokens de salida por función. */
  private final OutputTokenCaps caps;

  /** Muestreo que se le pide al proveedor para el corrector de prácticos. */
  private final PracticalGraderSampling practicalSampling;

  /** Modelos desplegados y sus credenciales. */
  private final ProviderCredentialRepository deployments;

  /** Invoca al proveedor seleccionado. */
  private final ProviderInvocationGateway gateway;

  /** Esfuerzo de razonamiento del copiloto de calibración, y de ninguna otra función. */
  private final CopilotReasoningEffort copilotEffort;

  /** Ajustes del evaluador B y del árbitro. */
  private final EvaluationTeamSettings teamSettings;

  /** @param deploymentsParam deployed models and credentials.
   * @param gatewayParam provider invocation gateway.
   * @param capsParam output-token caps per function.
   * @param runtimePropertiesParam runtime properties.
   * @param samplingParam sampling of the practical grader.
   * @param copilotEffortParam reasoning effort of the calibration copilot. */
  public LangChain4jModelAdapter(
      ProviderCredentialRepository deploymentsParam,
      ProviderInvocationGateway gatewayParam,
      OutputTokenCaps capsParam,
      ProviderRuntimeProperties runtimePropertiesParam,
      PracticalGraderSampling samplingParam,
      CopilotReasoningEffort copilotEffortParam) {
    this(deploymentsParam, gatewayParam, capsParam, runtimePropertiesParam, samplingParam, copilotEffortParam,
        EvaluationTeamSettings.unset());
  }

  /** @param deploymentsParam deployed models and credentials.
   * @param gatewayParam provider invocation gateway.
   * @param capsParam output-token caps per function.
   * @param runtimePropertiesParam runtime properties.
   * @param samplingParam sampling of the practical grader.
   * @param copilotEffortParam reasoning effort of the calibration copilot.
   * @param teamSettingsParam reasoning effort and caps of evaluator B and the arbiter. */
  @org.springframework.beans.factory.annotation.Autowired
  public LangChain4jModelAdapter(
      ProviderCredentialRepository deploymentsParam,
      ProviderInvocationGateway gatewayParam,
      OutputTokenCaps capsParam,
      ProviderRuntimeProperties runtimePropertiesParam,
      PracticalGraderSampling samplingParam,
      CopilotReasoningEffort copilotEffortParam,
      EvaluationTeamSettings teamSettingsParam) {
    this.teamSettings = teamSettingsParam;
    this.copilotEffort = copilotEffortParam;
    this.deployments = deploymentsParam;
    this.gateway = gatewayParam;
    this.caps = capsParam;
    this.practicalSampling = samplingParam;
    this.runtimeProperties = runtimePropertiesParam;
  }

  /** Constructor de compatibilidad para tests.
   * @param deploymentsParam deployed models and credentials.
   * @param gatewayParam provider invocation gateway.
   * @param evaluatorTokensParam EVALUATOR output-token cap.
   * @param generatorTokensParam GENERATOR output-token cap.
   * @param authoringTokensParam AUTHORING output-token cap. */
  public LangChain4jModelAdapter(
      ProviderCredentialRepository deploymentsParam,
      ProviderInvocationGateway gatewayParam,
      int evaluatorTokensParam,
      int generatorTokensParam,
      int authoringTokensParam) {
    this(deploymentsParam, gatewayParam,
        new OutputTokenCaps(evaluatorTokensParam, generatorTokensParam, authoringTokensParam,
            DEFAULT_AGENT_MAX_OUTPUT_TOKENS, DEFAULT_PRACTICAL_MAX_OUTPUT_TOKENS,
            DEFAULT_COPILOT_MAX_OUTPUT_TOKENS),
        new ProviderRuntimeProperties(ProviderRuntimeProperties.FALLBACK_DEFAULT_MAX_OUTPUT_TOKENS),
        PracticalGraderSampling.NONE, CopilotReasoningEffort.unset());
  }

  /** Test constructor that also sets the practical grader cap and sampling.
   * @param deploymentsParam deployed models and credentials.
   * @param gatewayParam provider invocation gateway.
   * @param practicalTokensParam PRACTICAL_GRADER output-token cap.
   * @param samplingParam sampling of the practical grader. */
  public LangChain4jModelAdapter(
      ProviderCredentialRepository deploymentsParam,
      ProviderInvocationGateway gatewayParam,
      int practicalTokensParam,
      PracticalGraderSampling samplingParam) {
    this(deploymentsParam, gatewayParam, new OutputTokenCaps(DEFAULT_EVALUATOR_MAX_OUTPUT_TOKENS,
        DEFAULT_GENERATOR_MAX_OUTPUT_TOKENS, DEFAULT_AUTHORING_MAX_OUTPUT_TOKENS,
        DEFAULT_AGENT_MAX_OUTPUT_TOKENS, practicalTokensParam, DEFAULT_COPILOT_MAX_OUTPUT_TOKENS),
        new ProviderRuntimeProperties(ProviderRuntimeProperties.FALLBACK_DEFAULT_MAX_OUTPUT_TOKENS),
        samplingParam, CopilotReasoningEffort.unset());
  }

  /** Invoca el deployment que ya resolvió la capa de aplicación. Lo busca sin
   * mirar el archivado de calibración en todas las funciones: archivar saca un
   * candidato de la calibración, no lo apaga, y el ruteo ya validó el estado del
   * deployment y de su credencial. Un curso que fijó su evaluador en un candidato
   * que después se archivó sigue evaluando.
   * @param invocation solicitud neutral con el deployment resuelto.
   * @return el resultado de la invocación.
   * @throws ResolvedDeploymentUnavailableException si faltan el deployment o su credencial */
  @Override
  public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
    var request = invocation.request();
    UUID deploymentId = invocation.deployment().id();
    var deployment =
        deployments.runtimeDeployment(deploymentId)
            .orElseThrow(() -> new ResolvedDeploymentUnavailableException(
                ResolvedDeploymentUnavailableException.Reason.DEPLOYMENT_MISSING, deploymentId));
    var resolved =
        deployments
            .get(invocation.credentialId() != null ? invocation.credentialId() : deployment.credentialId())
            .filter(value -> "ACTIVE".equals(value.state()))
            .orElseThrow(() -> new ResolvedDeploymentUnavailableException(
                ResolvedDeploymentUnavailableException.Reason.CREDENTIAL_INACTIVE, deploymentId));
    var credential = withDeploymentSessionHeader(resolved, deployment.credentialId());
    ProviderInvocation providerInvocation = providerInvocation(invocation, deployment.providerKey(), deployment.modelId());
    var streaming = request.conversation() == null ? null : request.conversation().streaming();
    ProviderReply reply;
    if (streaming != null) {
      var attempt = streaming.begin();
      reply = gateway.stream(deployment.id(), credential, providerInvocation, attempt.listener(),
          attempt.control());
    } else {
      reply = invocation.responseSchema() == null
          ? gateway.invoke(deployment.id(), credential, providerInvocation)
          : gateway.invoke(deployment.id(), credential, providerInvocation,
              new ResponseFormat("response", invocation.responseSchema()));
    }
    return new ModelInvocationResult(reply.text(), deployment.providerKey(), deployment.modelId(),
        reply.reportedUsage().inputTokens(), reply.reportedUsage().outputTokens())
        .withCompletion(new ModelInvocationResult.Completion(
            finish(reply.finishReason()), reply.reportedUsage().reasoningTokens(), reply.toolCalls(),
            reply.reportedUsage().cacheReadTokens()));
  }

  // La key de un alumno solo trae la URL base, pero hay hosts (opencode) que exigen un header de sesión en
  // cada pedido y lo declara la credencial del despliegue del ADMIN. Se toma de ahí, nunca de la key del
  // alumno, para que el alumno no pueda elegir un header.
  private ProviderCredentialPort.Credential withDeploymentSessionHeader(
      ProviderCredentialPort.Credential used, UUID deploymentCredentialId) {
    if (deploymentCredentialId == null || deploymentCredentialId.equals(used.id())
        || used.configuration().containsKey(SESSION_HEADER_FIELD)) {
      return used;
    }
    String header = deployments.get(deploymentCredentialId)
        .map(owner -> owner.configuration().get(SESSION_HEADER_FIELD)).orElse(null);
    if (header == null || header.isBlank()) {
      return used;
    }
    Map<String, String> merged = new HashMap<>(used.configuration());
    merged.put(SESSION_HEADER_FIELD, header);
    var status = used.status();
    return new ProviderCredentialPort.Credential(used.identity(), used.secrets(),
        new ProviderCredentialPort.CredentialStatus(Map.copyOf(merged), status.state(), status.createdAt(),
            status.courseCohortId(), status.rotatedAt(), status.ownerUserId()));
  }

  private ProviderInvocation providerInvocation(ResolvedModelInvocation invocation, String providerKey,
      String modelId) {
    var request = invocation.request();
    Supplier<Duration> remaining = invocation.operation() == null
        ? null : invocation.operation()::remaining;
    Duration timeout = remaining == null ? request.timeout() : remaining.get();
    if (timeout == null || timeout.compareTo(Duration.ofMillis(1)) < 0) {
      throw new InvocationDeadlineExceededException();
    }
    String prompt = request.systemPrompt() + "\n\n" + request.userPrompt();
    // El evaluador y el corrector de prácticos esperan un objeto JSON; el
    // resto responde en prosa.
    boolean structuredJson = request.function() == ModelFunction.EVALUATOR
        || request.function() == ModelFunction.PRACTICAL_GRADER
        || request.function().evaluationTeam();
    // El clasificador de intención tiene 1 s: con el razonamiento por
    // defecto (medium) gpt-oss-20b a veces no llega.
    var sampling = request.function() == ModelFunction.PRACTICAL_GRADER
        ? supportedSampling(providerKey, modelId) : PracticalGraderSampling.NONE;
    var settings = invocation.inference() != null
        ? explicitSettings(invocation.inference(), providerKey, modelId)
        : new InferenceSettings(
            "runtime-v2", sampling.temperature(), null, null, sampling.seed(), structuredJson,
            outputTokens(request.function(), invocation.maxOutputTokens(), invocation.outputCapOverride()),
            reasoningEffort(request.function(), modelId, sampling));
    ProviderInvocation providerInvocation = withRoles(request,
        new ProviderInvocation(modelId, prompt, settings, timeout, remaining, request.providerRetriesAllowed()));
    if (request.decision() != null && DecisionModels.isDecision(modelId)) {
      var question = request.decision();
      providerInvocation = providerInvocation.withDecision(new DecisionRequest(
          question.state(), question.key(), question.instructions(), question.criteria()));
    }
    return providerInvocation.withSessionId(ProviderSessionScope.current());
  }

  // El perfil de evaluación de la calibración manda tal cual, salvo lo que el
  // modelo declara no aceptar (el mismo criterio de capacidades que usa la
  // calibración); un proveedor que no informa nada conserva todo.
  private InferenceSettings explicitSettings(InferenceSettings requested, String providerKey, String modelId) {
    var capabilities = gateway.capabilitiesFor(providerKey, modelId);
    if (capabilities == null) {
      return requested;
    }
    return new InferenceSettings(requested.policyVersion(),
        capabilities.temperature() ? requested.temperature() : null,
        capabilities.topP() ? requested.topP() : null, requested.topK(),
        capabilities.seed() ? requested.seed() : null,
        requested.structuredJson() && capabilities.structuredJson(),
        requested.maxOutputTokens(), requested.reasoningEffort());
  }

  // El moderador pide "low" solo a gpt-oss, como siempre; el copiloto, el valor
  // de su propiedad; el corrector de prácticos, el de su muestreo. Cualquier otra
  // función o modelo no manda nada.
  private String reasoningEffort(ModelFunction function, String modelId, PracticalGraderSampling sampling) {
    return switch (function) {
      case MODERATOR -> modelId != null && modelId.contains("gpt-oss") ? "low" : null;
      case CALIBRATION_COPILOT -> copilotEffort.value();
      case EVALUATOR_B -> teamSettings.evaluatorBReasoningEffort();
      case EVALUATOR_ARBITER -> teamSettings.arbiterReasoningEffort();
      default -> sampling.reasoningEffort();
    };
  }

  // The practical grader sampling, without what the deployed model declares it
  // does not accept (same capability criterion as the calibration policy). A
  // provider that reports nothing keeps the configured values.
  private PracticalGraderSampling supportedSampling(String providerKey, String modelId) {
    var capabilities = gateway.capabilitiesFor(providerKey, modelId);
    if (capabilities == null) {
      return practicalSampling;
    }
    return new PracticalGraderSampling(
        capabilities.temperature() ? practicalSampling.temperature() : null,
        capabilities.seed() ? practicalSampling.seed() : null,
        practicalSampling.reasoningEffort());
  }

  // Native roles only where they are meant: a request with a conversation
  // (assistant, practical grader) and the tutor. Every other function keeps
  // the single flattened prompt it always sent.
  private static ProviderInvocation withRoles(ModelInvocationRequest request,
      ProviderInvocation invocation) {
    if (request.conversation() != null) {
      return invocation.withConversation(request.conversation().messages(), request.conversation().tools())
          .withPromptCacheKey(request.conversation().cacheKey());
    }
    if (request.function().tutorProfile() && request.systemPrompt() != null
        && !request.systemPrompt().isBlank()) {
      return invocation.withConversation(List.of(ChatMessage.system(request.systemPrompt()),
          ChatMessage.user(request.userPrompt())), List.of());
    }
    return invocation;
  }

  /** @param reason motivo normalizado por el proveedor
   * @return el motivo de dominio, o {@code null} si no se conoce */
  private static ModelRun.FinishReason finish(ProviderReply.FinishReason reason) {
    return switch (reason) {
      case STOP, TOOL_USE -> ModelRun.FinishReason.STOP;
      case LENGTH -> ModelRun.FinishReason.LENGTH;
      case BLOCKED -> ModelRun.FinishReason.CONTENT_FILTER;
      case UNKNOWN -> null;
    };
  }

  /** @param function función
   * @param requested tope pedido, o {@code null}
   * @param override tope explícito, o {@code null}
   * @return el override o el menor entre pedido y función */
  private int outputTokens(ModelFunction function, Integer requested, Integer override) {
    if (override != null) {
      return override;
    }
    int cap = switch (function) {
      case EVALUATOR -> caps.evaluator();
      case PRACTICAL_GRADER -> caps.practical();
      case GENERATOR -> caps.generator();
      case AUTHORING -> caps.authoring();
      case AGENT -> caps.agent();
      case CALIBRATION_COPILOT -> caps.copilot();
      case EVALUATOR_B -> teamSettings.evaluatorBMaxOutputTokens();
      case EVALUATOR_ARBITER -> teamSettings.arbiterMaxOutputTokens();
      default -> runtimeProperties.defaultMaxOutputTokens();
    };
    return requested == null ? cap : Math.min(requested, cap);
  }

  /** @return "deployment-selected": el proveedor real se resuelve por función */
  @Override
  public String provider() {
    return "deployment-selected";
  }

  /** @return "deployment-selected": el modelo real se resuelve por función */
  @Override
  public String model() {
    return "deployment-selected";
  }
}
