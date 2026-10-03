package ar.edu.utn.frc.tup.piv.llm.domain.generator;

// Proveedor, modelo y versión del prompt de un borrador, con el consumo total.
/** @param provider último proveedor que respondió, vacío si no hubo llamadas
 * @param model último modelo que respondió, vacío si no hubo llamadas
 * @param promptVersion versión del prompt usado
 * @param inputTokens tokens de entrada sumados
 * @param outputTokens tokens de salida sumados
 * @param calls llamadas al modelo */
public record ModelUsage(
    String provider, String model, String promptVersion, long inputTokens, long outputTokens, int calls) {

  /**
   * Uso inicial, sin llamadas.
   * @param promptVersion versión del prompt que se usará
   * @return uso en cero
   */
  public static ModelUsage none(String promptVersion) {
    return new ModelUsage("", "", promptVersion, 0, 0, 0);
  }

  /** Suma una llamada; los tokens no informados cuentan como cero.
   * @param replyProvider proveedor que respondió
   * @param replyModel modelo que respondió
   * @param tokensIn tokens de entrada informados, o {@code null}
   * @param tokensOut tokens de salida informados, o {@code null}
   * @return uso con la llamada sumada */
  public ModelUsage plus(
      String replyProvider, String replyModel, Integer tokensIn, Integer tokensOut) {
    return new ModelUsage(
        replyProvider != null ? replyProvider : this.provider,
        replyModel != null ? replyModel : this.model,
        promptVersion,
        inputTokens + (tokensIn == null ? 0 : tokensIn),
        outputTokens + (tokensOut == null ? 0 : tokensOut),
        calls + 1);
  }
}
