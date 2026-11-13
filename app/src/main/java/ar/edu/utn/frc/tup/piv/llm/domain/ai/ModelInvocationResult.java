package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.util.List;
import java.util.Objects;
import java.util.UUID;


public record ModelInvocationResult(
    String text, String provider, String model, Integer inputTokens, Integer outputTokens,
    UUID deploymentId, String profileHash, UUID profileSnapshotId,
    String systemPrompt, String userPrompt, UUID invocationId, Completion completion, String credentialScope) {

  /** Sin datos de cierre, motivo y razonamiento quedan desconocidos. */
  public ModelInvocationResult {
    if (completion == null) {
      completion = Completion.UNKNOWN;
    }
  }

  /** Resultado sin el alcance de la credencial, que pone quien eligió la key.
   * @param textParam texto
   * @param providerParam proveedor
   * @param modelParam modelo
   * @param inputTokensParam tokens de entrada
   * @param outputTokensParam tokens de salida
   * @param deploymentIdParam despliegue
   * @param profileHashParam hash del perfil
   * @param profileSnapshotIdParam snapshot del perfil
   * @param systemPromptParam prompt de sistema
   * @param userPromptParam prompt de usuario
   * @param invocationIdParam id de la invocación
   * @param completionParam cierre */
  public ModelInvocationResult(String textParam, String providerParam, String modelParam,
      Integer inputTokensParam, Integer outputTokensParam, UUID deploymentIdParam, String profileHashParam,
      UUID profileSnapshotIdParam, String systemPromptParam, String userPromptParam, UUID invocationIdParam,
      Completion completionParam) {
    this(textParam, providerParam, modelParam, inputTokensParam, outputTokensParam, deploymentIdParam,
        profileHashParam, profileSnapshotIdParam, systemPromptParam, userPromptParam, invocationIdParam,
        completionParam, null);
  }

  /** Construye el resultado sin conteo de tokens, para cuando el proveedor no
   * los informó.
   * @param textParam texto generado por el modelo
   * @param providerParam proveedor que generó la respuesta
   * @param modelParam modelo usado */
  public ModelInvocationResult(String textParam, String providerParam, String modelParam) {
    this(textParam, providerParam, modelParam, null, null, null, null, null, null, null,
        UUID.randomUUID(), null);
  }

  /** Construye un resultado con identidad de deployment y conteos de tokens. */
  public ModelInvocationResult(String textParam, String providerParam, String modelParam,
      Integer inputTokensParam, Integer outputTokensParam) {
    this(textParam, providerParam, modelParam, inputTokensParam, outputTokensParam, null, null,
        null, null, null, UUID.randomUUID(), null);
  }

  /** Construction preserving resolved structured profile identity. */
  public ModelInvocationResult(String textParam, String providerParam, String modelParam,
      Integer inputTokensParam, Integer outputTokensParam, UUID deploymentIdParam) {
    this(textParam, providerParam, modelParam, inputTokensParam, outputTokensParam,
        deploymentIdParam, null, null, null, null, UUID.randomUUID(), null);
  }

  /** Adds immutable EVALUATOR request context to a gateway response.
   * @param result provider response
   * @param context exact profile and prompt identity */
  public static ModelInvocationResult withEvaluatorContext(
      ModelInvocationResult result, EvaluatorContext context) {
    return new ModelInvocationResult(result.text(), result.provider(), result.model(),
        result.inputTokens(), result.outputTokens(), context.deploymentId(), context.profileHash(),
        context.profileSnapshotId(), context.systemPrompt(), context.userPrompt(), result.invocationId(),
        result.completion(), result.credentialScope());
  }

  /** @param completionParam cómo terminó la generación
   * @return el mismo resultado con ese cierre */
  public ModelInvocationResult withCompletion(Completion completionParam) {
    return new ModelInvocationResult(text, provider, model, inputTokens, outputTokens, deploymentId,
        profileHash, profileSnapshotId, systemPrompt, userPrompt, invocationId, completionParam, credentialScope);
  }

  /** @param scopeParam alcance de la key usada: {@code SYSTEM}, {@code COURSE}
   *     o {@code STUDENT}
   * @return el mismo resultado con ese alcance */
  public ModelInvocationResult withCredentialScope(String scopeParam) {
    return new ModelInvocationResult(text, provider, model, inputTokens, outputTokens, deploymentId,
        profileHash, profileSnapshotId, systemPrompt, userPrompt, invocationId, completion, scopeParam);
  }

  /** @return si el proveedor informó que la salida se cortó por el tope */
  public boolean truncated() {
    return completion.finish() == ModelRun.FinishReason.LENGTH;
  }

  /** Immutable EVALUATOR profile and prompt identity.
   * @param deploymentId selected deployment
   * @param profileHash effective profile hash
   * @param profileSnapshotId persisted profile snapshot ID
   * @param systemPrompt effective system prompt
   * @param userPrompt effective user prompt */
  public record EvaluatorContext(UUID deploymentId, String profileHash, UUID profileSnapshotId,
      String systemPrompt, String userPrompt) { }

  /** @return the tools the model asked to run; empty for a plain answer */
  public List<ToolCall> toolCalls() {
    return completion.toolCalls();
  }

  /** @param finish por qué terminó la generación, o {@code null} si se ignora
   * @param reasoningTokens parte de la salida que fue razonamiento, ya incluida en
   *     {@code outputTokens}, o {@code null} si no se informó
   * @param toolCalls tools the model asked to run; empty when it asked for none
   * @param cachedTokens input tokens served from the provider's prompt cache, or
   *     {@code null} if not reported */
  public record Completion(ModelRun.FinishReason finish, Integer reasoningTokens, List<ToolCall> toolCalls,
      Integer cachedTokens) {
    /** Cierre que el proveedor no informó. */
    public static final Completion UNKNOWN = new Completion(null, null);

    /** Keeps the tool calls immutable and non-null. */
    public Completion {
      toolCalls = List.copyOf(Objects.requireNonNullElse(toolCalls, List.of()));
    }

    /** Completion with tool calls and no cache information.
     * @param finishParam por qué terminó la generación
     * @param reasoningTokensParam tokens de razonamiento, o {@code null}
     * @param toolCallsParam tools the model asked to run */
    public Completion(ModelRun.FinishReason finishParam, Integer reasoningTokensParam,
        List<ToolCall> toolCallsParam) {
      this(finishParam, reasoningTokensParam, toolCallsParam, null);
    }

    /** Completion of an answer that asked for no tools.
     * @param finishParam por qué terminó la generación
     * @param reasoningTokensParam tokens de razonamiento, o {@code null} */
    public Completion(ModelRun.FinishReason finishParam, Integer reasoningTokensParam) {
      this(finishParam, reasoningTokensParam, List.of());
    }
  }

}
