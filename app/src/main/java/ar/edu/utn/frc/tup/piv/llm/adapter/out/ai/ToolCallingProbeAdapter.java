package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ToolCallingProbePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Asks a deployment, through the gateway like the other admin tests, to
 * call a trivial tool. A call that the provider adapter recovered from text
 * markup counts. */
@Component
public final class ToolCallingProbeAdapter implements ToolCallingProbePort {
  /** Name of the only tool of the probe. */
  static final String PROBE_TOOL = "record_check";
  /** Reason when the model answered with text and no tool call. */
  static final String NO_TOOL_CALL = "NO_TOOL_CALL";
  /** Reason when the model called another tool. */
  static final String WRONG_TOOL = "WRONG_TOOL";
  /** Reason when the arguments do not satisfy the probe schema. */
  static final String INVALID_ARGUMENTS = "INVALID_ARGUMENTS";
  /** Timeout of the probe call. */
  private static final int PROBE_TIMEOUT_SECONDS = 60;
  /** Schema of the probe tool. */
  private static final String SCHEMA =
      "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}},\"required\":[\"value\"]}";

  /** Deployments and credentials. */
  private final ProviderCredentialRepository repository;
  /** Calls the provider. */
  private final ProviderInvocationGateway gateway;
  /** Applies budget, breaker and usage record to the probe. */
  private final GatewayExecutor executor;
  /** Output-token default of the admin calls. */
  private final ProviderRuntimeProperties properties;
  /** Reads the arguments of the call. */
  private final ObjectMapper json;

  /** @param repositoryParam deployments and credentials
   * @param gatewayParam provider gateway
   * @param executorParam gateway executor
   * @param propertiesParam runtime defaults
   * @param jsonParam JSON mapper */
  public ToolCallingProbeAdapter(ProviderCredentialRepository repositoryParam,
      ProviderInvocationGateway gatewayParam, GatewayExecutor executorParam,
      ProviderRuntimeProperties propertiesParam, ObjectMapper jsonParam) {
    this.repository = repositoryParam;
    this.gateway = gatewayParam;
    this.executor = executorParam;
    this.properties = propertiesParam;
    this.json = jsonParam;
  }

  @Override
  public Optional<Outcome> probe(UUID deploymentId) {
    // Taken before the configuration is read, so a later change is detected
    // when the result is sealed.
    String fingerprint = repository.fingerprint(deploymentId);
    var deployment = repository.runtimeDeployment(deploymentId)
        .filter(value -> repository.inRequestOrganization(value.credentialId()));
    var credential = deployment.flatMap(value -> repository.get(value.credentialId()))
        .filter(value -> "ACTIVE".equals(value.state()));
    if (credential.isEmpty()) {
      return Optional.empty();
    }
    ProviderReply reply = send(deploymentId, credential.get(), deployment.get().modelId(),
        deployment.get().providerKey());
    String reason = failure(reply);
    return Optional.of(new Outcome(reason == null, reason, fingerprint));
  }

  private ProviderReply send(UUID id, ProviderCredentialPort.Credential credential, String modelId,
      String providerKey) {
    String prompt = "Call the tool " + PROBE_TOOL + " with value \"ok\".";
    var invocation = new ProviderInvocation(modelId, prompt,
        new InferenceSettings("admin-v2", null, null, null, null, false, properties.defaultMaxOutputTokens()),
        Duration.ofSeconds(PROBE_TIMEOUT_SECONDS))
        .withConversation(List.of(
            ChatMessage.system("This is a connectivity check. Answer only by calling the provided tool."),
            ChatMessage.user(prompt)),
            List.of(new ToolDefinition(PROBE_TOOL, "Records that the check ran", SCHEMA)));
    return executor.run(new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.EVALUATOR, providerKey, modelId),
        new GatewayExecutor.Execution<>(GatewayUsageLog.estimateTokens(prompt),
            Duration.ofSeconds(PROBE_TIMEOUT_SECONDS),
            new GatewayExecutor.Callbacks<>(() -> gateway.invoke(id, credential, invocation),
                reply -> new int[] {reply.inputTokens(), reply.outputTokens()}, reply -> { })),
        new GatewayExecutor.FailurePolicy("El proveedor no respondió a tiempo",
            "El proveedor no pudo responder la prueba", ModelUnavailableException::new, false),
        new AiCallAttribution(AiCallDomain.PLATFORM, null, null)));
  }

  // Null when the reply carries a structured call to the probe tool with a JSON
  // object as arguments; otherwise why it does not.
  private String failure(ProviderReply reply) {
    if (reply == null || reply.toolCalls().isEmpty()) {
      return NO_TOOL_CALL;
    }
    ToolCall call = reply.toolCalls().get(0);
    if (!PROBE_TOOL.equals(call.name())) {
      return WRONG_TOOL;
    }
    try {
      JsonNode arguments = json.readTree(call.argumentsJson());
      return arguments != null && arguments.isObject() && satisfiesSchema(arguments) ? null : INVALID_ARGUMENTS;
    } catch (JsonProcessingException invalid) {
      return INVALID_ARGUMENTS;
    }
  }

  // The probe schema is flat: every required property must be present and
  // every declared string property must be a string. No JSON-schema library
  // is on the classpath.
  private boolean satisfiesSchema(JsonNode arguments) throws JsonProcessingException {
    JsonNode schema = json.readTree(SCHEMA);
    for (JsonNode required : schema.path("required")) {
      if (!arguments.hasNonNull(required.asText())) {
        return false;
      }
    }
    for (var property : schema.path("properties").properties()) {
      JsonNode value = arguments.get(property.getKey());
      boolean string = "string".equals(property.getValue().path("type").asText());
      if (value != null && string && !value.isTextual()) {
        return false;
      }
    }
    return true;
  }
}
