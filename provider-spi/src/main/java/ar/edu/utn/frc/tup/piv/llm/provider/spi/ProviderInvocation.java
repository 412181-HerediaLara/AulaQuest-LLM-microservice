package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/** A request to a provider.
 * @param modelId model to call
 * @param prompt legacy single-prompt text; when {@code messages} is present it mirrors the last user turn
 * @param settings sampling and output settings
 * @param timeout hard timeout of the call
 * @param remainingTime remaining aggregate deadline, or {@code null}
 * @param providerRetriesAllowed whether the adapter may retry transient failures
 * @param decision typed decision question, or {@code null}
 * @param messages conversation with native roles, or {@code null} to send {@code prompt} as one user message
 * @param tools tools the model may ask for; empty for none */
@SuppressWarnings("PMD.CommentSize")
public record ProviderInvocation(
    String modelId, String prompt, InferenceSettings settings, Duration timeout,
    Supplier<Duration> remainingTime, boolean providerRetriesAllowed, DecisionRequest decision,
    List<ChatMessage> messages, List<ToolDefinition> tools) {

  /** Separator between system messages. */
  private static final String SEPARATOR = "\n\n";

  /** Normalizes the optional conversation fields. */
  @SuppressWarnings({"PMD.UnusedAssignment", "PMD.NullAssignment"})
  public ProviderInvocation {
    tools = tools == null ? List.of() : List.copyOf(tools);
    messages = messages == null ? null : List.copyOf(messages);
  }

  /** Construye una invocación de un solo prompt, con todos los parámetros anteriores.
   * @param modelIdParam modelo
   * @param promptParam prompt
   * @param settingsParam ajustes
   * @param timeoutParam plazo
   * @param remainingTimeParam plazo agregado, o {@code null}
   * @param providerRetriesAllowedParam reintentos del proveedor
   * @param decisionParam pregunta de decisión, o {@code null} */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam, Supplier<Duration> remainingTimeParam, boolean providerRetriesAllowedParam,
      DecisionRequest decisionParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, remainingTimeParam, providerRetriesAllowedParam,
        decisionParam, null, List.of());
  }

  /** Construye una invocación sin plazo agregado.
   * Conserva el comportamiento legacy. */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, null, true, null);
  }

  /** Construye una invocación con plazo agregado y defaults legacy del provider. */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam, Supplier<Duration> remainingTimeParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, remainingTimeParam, true, null);
  }

  /** Construye una invocación con plazo agregado, retries y sin decisión. */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam, Supplier<Duration> remainingTimeParam, boolean providerRetriesAllowedParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, remainingTimeParam,
        providerRetriesAllowedParam, null);
  }

  /** @return timeout positivo revalidado justo antes de invocar el SDK */
  public Duration effectiveTimeout() {
    Duration remaining = remainingTime == null ? timeout : remainingTime.get();
    if (remaining == null || remaining.toMillis() < 1) {
      throw new InvocationDeadlineExceededException();
    }
    return remaining.compareTo(timeout) < 0 ? remaining : timeout;
  }

  /** Crea una copia de esta invocación con la pregunta de decisión indicada.
   * @param decisionParam pregunta de decisión a adjuntar
   * @return nuevo {@code ProviderInvocation} con {@code decision = decisionParam} */
  public ProviderInvocation withDecision(DecisionRequest decisionParam) {
    return new ProviderInvocation(modelId, prompt, settings, timeout, remainingTime,
        providerRetriesAllowed, decisionParam, messages, tools);
  }

  /** Crea una copia con la conversación por roles y las tools indicadas.
   * @param conversation mensajes con rol, el sistema primero
   * @param toolList tools que el modelo puede pedir
   * @return nuevo {@code ProviderInvocation} que se envía por roles nativos */
  public ProviderInvocation withConversation(List<ChatMessage> conversation, List<ToolDefinition> toolList) {
    return new ProviderInvocation(modelId, prompt, settings, timeout, remainingTime,
        providerRetriesAllowed, decision, conversation, toolList);
  }

  /** @return the system instructions of the conversation, joined; empty when there are none */
  public String systemText() {
    if (messages == null) {
      return "";
    }
    return messages.stream().filter(message -> message.role() == ChatMessage.Role.SYSTEM)
        .map(ChatMessage::text).collect(java.util.stream.Collectors.joining(SEPARATOR));
  }

  /** @return the conversation without its system messages; empty when sent as one prompt */
  public List<ChatMessage> turns() {
    if (messages == null) {
      return List.of();
    }
    return messages.stream().filter(message -> message.role() != ChatMessage.Role.SYSTEM).toList();
  }
}
