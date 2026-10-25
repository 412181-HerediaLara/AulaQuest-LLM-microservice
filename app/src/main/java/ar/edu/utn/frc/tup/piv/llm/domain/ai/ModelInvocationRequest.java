package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.time.Duration;

/** @param function función de IA invocada
 * @param systemPrompt instrucciones de sistema
 * @param userPrompt prompt de usuario, siempre tratado como dato
 * @param timeout tiempo máximo de espera
 * @param modelId modelo asignado
 * @param providerRetriesAllowed permite retries internos del provider
 * @param decision pregunta de decisión tipada; {@code null} en un chat común */
public record ModelInvocationRequest(
    ModelFunction function,
    String systemPrompt,
    String userPrompt,
    Duration timeout,
    String modelId,
    boolean providerRetriesAllowed,
    DecisionQuestion decision) {

  /** Constructor compatible de 6 argumentos: {@code decision = null}. */
  public ModelInvocationRequest(ModelFunction functionParam, String systemPromptParam, String userPromptParam,
      Duration timeoutParam, String modelIdParam, boolean providerRetriesAllowedParam) {
    this(functionParam, systemPromptParam, userPromptParam, timeoutParam, modelIdParam,
        providerRetriesAllowedParam, null);
  }

  /** Constructor compatible: los perfiles existentes conservan retries del provider. */
  public ModelInvocationRequest(ModelFunction functionParam, String systemPromptParam, String userPromptParam,
      Duration timeoutParam, String modelIdParam) {
    this(functionParam, systemPromptParam, userPromptParam, timeoutParam, modelIdParam, true, null);
  }

  /** Construye el pedido usando el modelo por defecto del adaptador (sin {@code
   * modelId} explícito).
   * @param functionParam función de IA para la que se invoca el modelo
   * @param systemPromptParam instrucciones de sistema
   * @param userPromptParam prompt de usuario
   * @param timeoutParam tiempo máximo de espera de la invocación */
  public ModelInvocationRequest(
      ModelFunction functionParam, String systemPromptParam, String userPromptParam, Duration timeoutParam) {
    this(functionParam, systemPromptParam, userPromptParam, timeoutParam, null, true, null);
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
        modelId, providerRetriesAllowed, decisionParam);
  }
}
