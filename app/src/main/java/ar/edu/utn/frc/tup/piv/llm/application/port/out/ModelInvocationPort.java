package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;

/** El puerto que pide `LLM-S01-H10`: invocar un modelo sin que la función de IA
 * conozca el proveedor concreto. No importa ningún SDK de proveedor (regla del
 * ADR, H01) — vive en `domain`, sin dependencias de Spring. */
public interface ModelInvocationPort {
  /** Invoca el modelo con el request dado, sin que el llamador conozca el
   * proveedor concreto.
   * @param request parámetros de la invocación (prompt, settings
   * @return resultado de la invocación al modelo */
  ModelInvocationResult invoke(ModelInvocationRequest request);

  /** @return nombre del proveedor concreto detrás de este puerto (p. ej */
  String provider();

  /** @return identificador del modelo concreto invocado por este puerto */
  String model();
}
