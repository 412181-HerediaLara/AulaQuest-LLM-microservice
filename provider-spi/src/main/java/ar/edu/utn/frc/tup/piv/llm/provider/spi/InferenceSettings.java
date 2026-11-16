package ar.edu.utn.frc.tup.piv.llm.provider.spi;

// reasoningEffort: "none", "low", "medium" o "high" si el modelo razona,
// o null para el valor del proveedor; el adapter que no lo soporta lo ignora.
public record InferenceSettings(
    String policyVersion,
    Double temperature,
    Double topP,
    Integer topK,
    Long seed,
    boolean structuredJson,
    int maxOutputTokens,
    String reasoningEffort) {

  /** Sin esfuerzo de razonamiento: el proveedor usa el suyo. */
  public InferenceSettings(String policyVersionParam, Double temperatureParam, Double topPParam,
      Integer topKParam, Long seedParam, boolean structuredJsonParam, int maxOutputTokensParam) {
    this(policyVersionParam, temperatureParam, topPParam, topKParam, seedParam, structuredJsonParam,
        maxOutputTokensParam, null);
  }
}
