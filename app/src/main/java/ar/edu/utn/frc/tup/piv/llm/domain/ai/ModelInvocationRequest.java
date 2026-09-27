package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.time.Duration;

/** Pedido al {@link ModelInvocationPort}. El prompt de usuario es siempre dato.
 * @param function función de IA para la que se invoca el modelo
 * @param systemPrompt instrucciones de sistema
 * @param userPrompt prompt de usuario
 * @param timeout tiempo máximo de espera de la invocación
 * @param modelId modelo asignado a la función */
public record ModelInvocationRequest(
    ModelFunction function,
    String systemPrompt,
    String userPrompt,
    Duration timeout,
    String modelId) {
  /** Construye el pedido usando el modelo por defecto del adaptador (sin {@code
   * modelId} explícito).
   * @param functionParam función de IA para la que se invoca el modelo
   * @param systemPromptParam instrucciones de sistema
   * @param userPromptParam prompt de usuario
   * @param timeoutParam tiempo máximo de espera de la invocación */
  public ModelInvocationRequest(
      ModelFunction functionParam, String systemPromptParam, String userPromptParam, Duration timeoutParam) {
    this(functionParam, systemPromptParam, userPromptParam, timeoutParam, null);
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
}
