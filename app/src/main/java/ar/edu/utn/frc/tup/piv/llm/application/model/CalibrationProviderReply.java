package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Application response from a calibration model invocation.
 * @param text generated response
 * @param inputTokens input token count
 * @param outputTokens output token count
 * @param providerFingerprint provider fingerprint
 */
public record CalibrationProviderReply(
    String text, int inputTokens, int outputTokens, String providerFingerprint) { }
