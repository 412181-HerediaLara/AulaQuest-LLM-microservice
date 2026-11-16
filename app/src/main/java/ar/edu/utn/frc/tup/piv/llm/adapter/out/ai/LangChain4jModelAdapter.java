package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.DecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Implementación del puerto runtime delegada al registro Strategy de proveedores. */
@SuppressWarnings("PMD.CommentSize")
@Component
public class LangChain4jModelAdapter implements ModelInvocationPort {
  /** Parámetros de ejecución en tiempo de corrida; el valor por defecto es 512. */
  private final ProviderRuntimeProperties runtimeProperties;

  /** Tope mínimo admitido para los topes configurables. */
  private static final int MIN_OUTPUT_TOKENS = 1;
  /** Tope del agente por defecto, igual al de {@code llm.agent.max-output-tokens}. */
  private static final int DEFAULT_AGENT_MAX_OUTPUT_TOKENS = 1024;
  /** Tope del copiloto de calibración por defecto, igual al de {@code llm.calibration-copilot.max-output-tokens}. */
  private static final int DEFAULT_COPILOT_MAX_OUTPUT_TOKENS = 2000;

  /** Tope del evaluador: holgura para el razonamiento de modelos como gpt-oss. */
  private final int evaluatorMaxOutputTokens;

  /** Tope del generador: con 512, gpt-oss razonaba y la pregunta llegaba vacía. */
  private final int generatorMaxOutputTokens;

  /** AUTHORING cap: it returns complete files, not a short question. */
  private final int authoringMaxOutputTokens;

  /** Tope del agente cuando usa su función propia. */
  private final int agentMaxOutputTokens;

  /** Tope del copiloto de calibración por turno. */
  private final int copilotMaxOutputTokens;

  /** Modelos desplegados y sus credenciales. */
  private final ProviderCredentialRepository deployments;

  /** Invoca al proveedor seleccionado. */
  private final ProviderInvocationGateway gateway;

  /** @param deploymentsParam deployed models and credentials.
   * @param gatewayParam provider invocation gateway.
   * @param evaluatorTokensParam EVALUATOR output-token cap.
   * @param generatorTokensParam GENERATOR output-token cap.
   * @param authoringTokensParam AUTHORING output-token cap.
   * @param agentTokensParam AGENT output-token cap.
   * @param copilotTokensParam CALIBRATION_COPILOT output-token cap.
   * @param runtimePropertiesParam runtime properties. */
  @org.springframework.beans.factory.annotation.Autowired
  public LangChain4jModelAdapter(
      ProviderCredentialRepository deploymentsParam,
      ProviderInvocationGateway gatewayParam,
      @Value("${llm.evaluation.max-output-tokens:2048}") int evaluatorTokensParam,
      @Value("${llm.generator.max-output-tokens:2048}") int generatorTokensParam,
      @Value("${llm.authoring.max-output-tokens:8192}") int authoringTokensParam,
      @Value("${llm.agent.max-output-tokens:1024}") int agentTokensParam,
      @Value("${llm.calibration-copilot.max-output-tokens:2000}") int copilotTokensParam,
      ProviderRuntimeProperties runtimePropertiesParam) {
    if (evaluatorTokensParam < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.evaluation.max-output-tokens debe ser positivo");
    }
    if (generatorTokensParam < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.generator.max-output-tokens debe ser positivo");
    }
    if (authoringTokensParam < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.authoring.max-output-tokens must be positive");
    }
    if (agentTokensParam < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.agent.max-output-tokens debe ser positivo");
    }
    if (copilotTokensParam < MIN_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.calibration-copilot.max-output-tokens debe ser positivo");
    }
    this.deployments = deploymentsParam;
    this.gateway = gatewayParam;
    this.evaluatorMaxOutputTokens = evaluatorTokensParam;
    this.generatorMaxOutputTokens = generatorTokensParam;
    this.authoringMaxOutputTokens = authoringTokensParam;
    this.agentMaxOutputTokens = agentTokensParam;
    this.copilotMaxOutputTokens = copilotTokensParam;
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
    this(deploymentsParam, gatewayParam, evaluatorTokensParam, generatorTokensParam,
        authoringTokensParam, DEFAULT_AGENT_MAX_OUTPUT_TOKENS, DEFAULT_COPILOT_MAX_OUTPUT_TOKENS,
        new ProviderRuntimeProperties(ProviderRuntimeProperties.FALLBACK_DEFAULT_MAX_OUTPUT_TOKENS));
  }

  /** Invoca el deployment que ya resolvió la capa de aplicación.
   * @param invocation solicitud neutral con el deployment resuelto.
   * @return el resultado de la invocación.
   * @throws ModelUnavailableException si faltan el deployment o su credencial */
  @Override
  public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
    var request = invocation.request();
    var deployment =
        (request.function().tutorProfile()
            ? deployments.runtimeDeployment(invocation.deployment().id())
            : deployments.forId(invocation.deployment().id()))
            .orElseThrow(
                () -> new ModelUnavailableException("El deployment resuelto no está disponible"));
    var credential =
        deployments
            .get(invocation.credentialId() != null ? invocation.credentialId() : deployment.credentialId())
            .filter(value -> "ACTIVE".equals(value.state()))
            .orElseThrow(
                () -> new ModelUnavailableException("La credencial del deployment no está activa"));
    ProviderInvocation providerInvocation = providerInvocation(invocation, deployment.modelId());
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

  private ProviderInvocation providerInvocation(ResolvedModelInvocation invocation, String modelId) {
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
        || request.function() == ModelFunction.PRACTICAL_GRADER;
    // El clasificador de intención tiene 1 s: con el razonamiento por
    // defecto (medium) gpt-oss-20b a veces no llega.
    var settings = new InferenceSettings(
        "runtime-v2", null, null, null, null, structuredJson,
        outputTokens(request.function(), invocation.maxOutputTokens(), invocation.outputCapOverride()),
        request.function() == ModelFunction.MODERATOR ? "low" : null);
    ProviderInvocation providerInvocation = withRoles(request,
        new ProviderInvocation(modelId, prompt, settings, timeout, remaining, request.providerRetriesAllowed()));
    if (request.decision() != null && DecisionModels.isDecision(modelId)) {
      var question = request.decision();
      providerInvocation = providerInvocation.withDecision(new DecisionRequest(
          question.state(), question.key(), question.instructions(), question.criteria()));
    }
    return providerInvocation.withSessionId(ProviderSessionScope.current());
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
      case EVALUATOR, PRACTICAL_GRADER -> evaluatorMaxOutputTokens;
      case GENERATOR -> generatorMaxOutputTokens;
      case AUTHORING -> authoringMaxOutputTokens;
      case AGENT -> agentMaxOutputTokens;
      case CALIBRATION_COPILOT -> copilotMaxOutputTokens;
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
