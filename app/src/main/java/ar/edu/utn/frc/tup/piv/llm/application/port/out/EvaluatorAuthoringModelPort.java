package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;

/**
 * Pide al modelo de la función generador, por el AI Gateway, el texto del
 * asistente del evaluador del tutor. El curso sale del {@code AiCallScope}
 * vigente; quien lo usa no conoce proveedor, modelo ni credenciales.
 */
public interface EvaluatorAuthoringModelPort {

  /**
   * Hace una llamada al modelo.
   *
   * @param systemPrompt instrucciones fijas del asistente
   * @param userPrompt datos del docente, delimitados como dato
   * @return respuesta cruda del modelo, sin validar
   */
  ModelInvocationResult ask(String systemPrompt, String userPrompt);

  /**
   * Hace una llamada con tope propio de tokens de salida (respuestas cortas).
   *
   * @param systemPrompt instrucciones fijas del asistente
   * @param userPrompt datos del docente, delimitados como dato
   * @param maxOutputTokens tope de tokens de salida, positivo
   * @return respuesta cruda del modelo, sin validar
   */
  ModelInvocationResult ask(String systemPrompt, String userPrompt, int maxOutputTokens);
}
