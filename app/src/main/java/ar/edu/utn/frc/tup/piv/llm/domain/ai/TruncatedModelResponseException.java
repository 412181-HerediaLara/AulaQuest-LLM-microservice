package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** El proveedor cortó la salida del evaluador por el tope de tokens: el JSON
 * no está completo y no se evalúa aunque parezca válido. */
public class TruncatedModelResponseException extends InvalidModelResponseException {
  /** Serialization identifier for this domain exception. */
  private static final long serialVersionUID = 1L;
  /** Detalle fijo, sin contenido de la respuesta. */
  public static final String DETAIL = "La respuesta del evaluador llegó truncada por el tope de salida";

  /** Crea la excepción con el detalle fijo. */
  public TruncatedModelResponseException() {
    super(DETAIL);
  }

  /** @param function función que generó la respuesta
   * @param result respuesta del proveedor
   * @return la misma respuesta, si no es un evaluador truncado
   * @throws TruncatedModelResponseException si es del evaluador y se cortó */
  public static ModelInvocationResult rejectTruncatedEvaluator(
      ModelFunction function, ModelInvocationResult result) {
    if ((function == ModelFunction.EVALUATOR || function.evaluationTeam()) && result.truncated()) {
      throw new TruncatedModelResponseException();
    }
    return result;
  }
}
