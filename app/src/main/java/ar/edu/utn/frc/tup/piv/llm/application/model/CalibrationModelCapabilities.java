package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Capabilities used to select calibration inference settings.
 * @param inference inference parameter capabilities
 * @param features provider feature capabilities
 */
public record CalibrationModelCapabilities(Inference inference, Features features) {
  /** Inference parameter support.
   * @param seed seed support
   * @param temperature temperature support
   * @param topP top-p support
   * @param topK top-k support
   */
  public record Inference(boolean seed, boolean temperature, boolean topP, boolean topK) { }

  /** Provider feature support.
   * @param modelDiscovery model discovery support
   * @param streaming streaming support
   * @param structuredJson structured JSON support
   * @param providerFingerprint fingerprint support
   */
  public record Features(boolean modelDiscovery, boolean streaming, boolean structuredJson,
      boolean providerFingerprint) { }
}
