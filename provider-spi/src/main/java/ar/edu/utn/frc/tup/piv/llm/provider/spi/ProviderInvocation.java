package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

// A request to a provider: model to call; legacy single-prompt text (with
// messages it mirrors the last user turn); sampling and output settings;
// hard timeout; remaining aggregate deadline (or null); whether the adapter
// may retry transient failures; typed decision question (or null); the
// conversation with native roles (or null to send the prompt as one user
// message); the tools the model may ask for (empty for none); the stable
// session id of the conversation it belongs to (or null for none); and a stable
// key that groups calls sharing a prompt prefix, for providers that route
// their prompt cache by it (or null; a provider that has no such field
// ignores it); and whether the provider must not store the exchange (the key
// belongs to a student, so the request asks for no storage).
public record ProviderInvocation(
    String modelId, String prompt, InferenceSettings settings, Duration timeout,
    Supplier<Duration> remainingTime, boolean providerRetriesAllowed, DecisionRequest decision,
    List<ChatMessage> messages, List<ToolDefinition> tools, String sessionId, String promptCacheKey,
    boolean forbidProviderStorage) {

  /** Separator between system messages. */
  private static final String SEPARATOR = "\n\n";

  /** Normalizes the optional conversation fields. */
  public ProviderInvocation {
    tools = List.copyOf(Objects.requireNonNullElse(tools, List.of()));
    messages = Optional.ofNullable(messages).map(List::copyOf).orElse(null);
  }

  /** Construye la invocación con la conversación y sin la marca de no guardar.
   * La marca solo la pone {@link #withoutProviderStorage()}. */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam, Supplier<Duration> remainingTimeParam, boolean providerRetriesAllowedParam,
      DecisionRequest decisionParam, List<ChatMessage> messagesParam, List<ToolDefinition> toolsParam,
      String sessionIdParam, String promptCacheKeyParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, remainingTimeParam, providerRetriesAllowedParam,
        decisionParam, messagesParam, toolsParam, sessionIdParam, promptCacheKeyParam, false);
  }

  /** Construye una invocación de un solo prompt, con todos los parámetros
   * anteriores y sin conversación. */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam, Supplier<Duration> remainingTimeParam, boolean providerRetriesAllowedParam,
      DecisionRequest decisionParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, remainingTimeParam, providerRetriesAllowedParam,
        decisionParam, null, List.of(), null, null, false);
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
        providerRetriesAllowed, decisionParam, messages, tools, sessionId, promptCacheKey, forbidProviderStorage);
  }

  /** Crea una copia con la conversación por roles y las tools indicadas.
   * @param conversation mensajes con rol, el sistema primero
   * @param toolList tools que el modelo puede pedir
   * @return nuevo {@code ProviderInvocation} que se envía por roles nativos */
  public ProviderInvocation withConversation(List<ChatMessage> conversation, List<ToolDefinition> toolList) {
    return new ProviderInvocation(modelId, prompt, settings, timeout, remainingTime,
        providerRetriesAllowed, decision, conversation, toolList, sessionId, promptCacheKey, forbidProviderStorage);
  }

  /** @param key key of the calls sharing this prompt prefix, or {@code null}
   * @return the same call carrying that prompt cache key */
  public ProviderInvocation withPromptCacheKey(String key) {
    return new ProviderInvocation(modelId, prompt, settings, timeout, remainingTime,
        providerRetriesAllowed, decision, messages, tools, sessionId, key, forbidProviderStorage);
  }

  /** Crea una copia con el id de sesión indicado.
   * @param sessionIdParam id estable de la conversación; null = sin sesión
   * @return nuevo {@code ProviderInvocation} con ese id de sesión */
  public ProviderInvocation withSessionId(String sessionIdParam) {
    return new ProviderInvocation(modelId, prompt, settings, timeout, remainingTime,
        providerRetriesAllowed, decision, messages, tools, sessionIdParam, promptCacheKey, forbidProviderStorage);
  }

  /** @return the same call asking the provider not to store the exchange */
  public ProviderInvocation withoutProviderStorage() {
    return new ProviderInvocation(modelId, prompt, settings, timeout, remainingTime,
        providerRetriesAllowed, decision, messages, tools, sessionId, promptCacheKey, true);
  }

  /** @return the system instructions of the conversation, joined; empty when there
   *     are none */
  public String systemText() {
    if (messages == null) {
      return "";
    }
    return messages.stream().filter(message -> message.role() == ChatMessage.Role.SYSTEM)
        .map(ChatMessage::text).collect(java.util.stream.Collectors.joining(SEPARATOR));
  }

  /** @return the conversation without its system messages; empty when sent as one
   *     prompt */
  public List<ChatMessage> turns() {
    if (messages == null) {
      return List.of();
    }
    return messages.stream().filter(message -> message.role() != ChatMessage.Role.SYSTEM).toList();
  }
}
