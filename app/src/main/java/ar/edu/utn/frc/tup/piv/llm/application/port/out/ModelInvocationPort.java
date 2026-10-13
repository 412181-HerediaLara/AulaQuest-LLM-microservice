package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;

/** El puerto que pide `LLM-S01-H10`: invocar un modelo sin que la función de IA
 * conozca el proveedor concreto. No importa ningún SDK de proveedor (regla del
 * ADR, H01) — vive en `domain`, sin dependencias de Spring. */
public interface ModelInvocationPort {
  /** Invoca el modelo con la asignación de deployment ya resuelta por la capa
   * de aplicación.
   * @param invocation request neutral más deployment resuelto
   * @return resultado de la invocación al modelo */
  ModelInvocationResult invoke(ResolvedModelInvocation invocation);

  /** Ruta legacy para tests antiguos: el runtime productivo requiere que la
   * aplicación resuelva el deployment antes de invocar el puerto.
   * @param request request neutral sin deployment resuelto
   * @return nunca retorna correctamente */
  default ModelInvocationResult invoke(ModelInvocationRequest request) {
    throw new IllegalStateException("La invocación runtime requiere un deployment resuelto");
  }

  /** @return nombre lógico del proveedor declarado por este puerto. */
  String provider();

  /** @return identificador del modelo concreto invocado por este puerto */
  String model();
}
