package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

/** Vista legacy para métricas y presupuesto.
 * La evidencia física nullable se conserva por separado.
 * @param input tokens de entrada para la vista compatible
 * @param output tokens de salida para la vista compatible */
record GatewayAttemptUsage(int input, int output) {
  /** @param <T> tipo del resultado
   * @param spec callbacks existentes
   * @param result resultado del adapter
   * @return conteos compatibles con los consumidores legacy */
  static <T> GatewayAttemptUsage from(GatewayExecutor.Spec<T> spec, T result) {
    int[] tokens = spec.usage() == null ? null : spec.usage().apply(result);
    return new GatewayAttemptUsage(tokens == null ? spec.inputTokens() : tokens[0], tokens == null ? 0 : tokens[1]);
  }
}
