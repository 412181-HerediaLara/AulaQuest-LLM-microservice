package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Respuesta cruda del adaptador, antes de cualquier guardarraíl de salida.
 * @param text texto generado por el modelo
 * @param provider proveedor que generó la respuesta
 * @param model modelo usado
 * @param inputTokens tokens de entrada reportados por el proveedor
 * @param outputTokens tokens de salida reportados por el proveedor */
public record ModelInvocationResult(
    String text, String provider, String model, Integer inputTokens, Integer outputTokens) {

  /** Construye el resultado sin conteo de tokens, para cuando el proveedor no
   * los informó.
   * @param textParam texto generado por el modelo
   * @param providerParam proveedor que generó la respuesta
   * @param modelParam modelo usado */
  public ModelInvocationResult(String textParam, String providerParam, String modelParam) {
    this(textParam, providerParam, modelParam, null, null);
  }
}
