package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.time.Duration;

// `//` y no Javadoc: Checkstyle exige @param por componente y PMD
// CommentSize topa el Javadoc en 6 líneas. Componentes: función de IA,
// instrucciones de sistema, prompt de usuario (siempre dato), tiempo máximo,
// modelo asignado, retries internos del provider y pregunta de decisión
// tipada (null salvo Jev en MODERATOR).
@SuppressWarnings("PMD.CommentSize")
public record ModelInvocationRequest(
    ModelFunction function,
    String systemPrompt,
    String userPrompt,
    Duration timeout,
    String modelId,
    boolean providerRetriesAllowed,
    DecisionQuestion decision,
    AssistantConversation conversation) {

  /** Compatible 7-argument constructor: {@code conversation = null}. */
  public ModelInvocationRequest(ModelFunction functionParam, String systemPromptParam, String userPromptParam,
      Duration timeoutParam, String modelIdParam, boolean providerRetriesAllowedParam,
      DecisionQuestion decisionParam) {
    this(functionParam, systemPromptParam, userPromptParam, timeoutParam, modelIdParam,
        providerRetriesAllowedParam, decisionParam, null);
  }

  /** Constructor compatible de 6 argumentos: {@code decision = null}. */
  public ModelInvocationRequest(ModelFunction functionParam, String systemPromptParam, String userPromptParam,
      Duration timeoutParam, String modelIdParam, boolean providerRetriesAllowedParam) {
    this(functionParam, systemPromptParam, userPromptParam, timeoutParam, modelIdParam,
        providerRetriesAllowedParam, null, null);
  }

  /** Constructor compatible: los perfiles existentes conservan retries del provider. */
  public ModelInvocationRequest(ModelFunction functionParam, String systemPromptParam, String userPromptParam,
      Duration timeoutParam, String modelIdParam) {
    this(functionParam, systemPromptParam, userPromptParam, timeoutParam, modelIdParam, true, null, null);
  }

  /** Construye el pedido usando el modelo por defecto del adaptador (sin {@code
   * modelId} explícito).
   * @param functionParam función de IA para la que se invoca el modelo
   * @param systemPromptParam instrucciones de sistema
   * @param userPromptParam prompt de usuario
   * @param timeoutParam tiempo máximo de espera de la invocación */
  public ModelInvocationRequest(
      ModelFunction functionParam, String systemPromptParam, String userPromptParam, Duration timeoutParam) {
    this(functionParam, systemPromptParam, userPromptParam, timeoutParam, null, true, null, null);
  }

  /** Valida que la función, el prompt de usuario y el timeout sean
   * consistentes. */
  public ModelInvocationRequest {
    if (function == null) {
      throw new IllegalArgumentException("function es obligatoria");
    }
    if (userPrompt == null || userPrompt.isBlank()) {
      throw new IllegalArgumentException("userPrompt es obligatorio");
    }
    if (timeout == null || timeout.isZero() || timeout.isNegative()) {
      throw new IllegalArgumentException("timeout debe ser positivo");
    }
  }

  /** Crea una copia de este pedido con la pregunta de decisión indicada.
   * @param decisionParam pregunta de decisión a adjuntar
   * @return copia de {@code ModelInvocationRequest} con la pregunta */
  public ModelInvocationRequest withDecision(DecisionQuestion decisionParam) {
    return new ModelInvocationRequest(function, systemPrompt, userPrompt, timeout,
        modelId, providerRetriesAllowed, decisionParam, conversation);
  }

  /** Crea una copia de este pedido que viaja con roles nativos.
   * @param conversationParam mensajes con rol y tools, o {@code null} para un solo prompt
   * @return copia de {@code ModelInvocationRequest} con la conversación */
  public ModelInvocationRequest withConversation(AssistantConversation conversationParam) {
    return new ModelInvocationRequest(function, systemPrompt, userPrompt, timeout,
        modelId, providerRetriesAllowed, decision, conversationParam);
  }
}
