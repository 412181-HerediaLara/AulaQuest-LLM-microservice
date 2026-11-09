package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** What a provider or model supports.
 * @param modelDiscovery lists its models
 * @param streaming streams tokens for real
 * @param structuredJson honors a JSON schema
 * @param seed accepts a seed
 * @param temperature accepts a temperature
 * @param topP accepts top-p
 * @param topK accepts top-k
 * @param providerFingerprint reports a backend fingerprint
 * @param tools accepts tool definitions and returns tool calls */
@SuppressWarnings("PMD.CommentSize")
public record ProviderCapabilities(
    boolean modelDiscovery,
    boolean streaming,
    boolean structuredJson,
    boolean seed,
    boolean temperature,
    boolean topP,
    boolean topK,
    boolean providerFingerprint,
    boolean tools) {
  /** Capabilities of a provider without tool support.
   * @param modelDiscoveryParam lists its models
   * @param streamingParam streams tokens for real
   * @param structuredJsonParam honors a JSON schema
   * @param seedParam accepts a seed
   * @param temperatureParam accepts a temperature
   * @param topPParam accepts top-p
   * @param topKParam accepts top-k
   * @param providerFingerprintParam reports a backend fingerprint */
  public ProviderCapabilities(boolean modelDiscoveryParam, boolean streamingParam, boolean structuredJsonParam,
      boolean seedParam, boolean temperatureParam, boolean topPParam, boolean topKParam,
      boolean providerFingerprintParam) {
    this(modelDiscoveryParam, streamingParam, structuredJsonParam, seedParam, temperatureParam, topPParam,
        topKParam, providerFingerprintParam, false);
  }
}
