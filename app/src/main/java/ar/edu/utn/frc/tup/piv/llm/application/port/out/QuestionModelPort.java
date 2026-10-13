package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;

/**
 * Pide al modelo asignado a la función generador el texto de una pregunta. La
 * implementación pasa por el AI Gateway; quien la usa no conoce proveedor,
 * modelo ni credenciales.
 */
public interface QuestionModelPort {

  /**
   * Hace una llamada al modelo.
   *
   * @param systemPrompt instrucciones fijas del generador
   * @param userPrompt pedido de una pregunta, con el material como dato
   * @return respuesta cruda del modelo, sin validar
   */
  ModelInvocationResult ask(String systemPrompt, String userPrompt);
}
