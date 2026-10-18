package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Application response from a calibration model invocation.
 * Internal, short-lived execution envelope: never serialize, cache or log it as a value DTO.
 * The callback retains the physical session and participates in record-generated value methods.
 * Separating that capability from the data record remains a follow-up, not a public contract.
 * @param text generated response
 * @param inputTokens input token count
 * @param outputTokens output token count
 * @param providerFingerprint provider fingerprint
 * @param validation internal attempt refinement, never a public response field
 */
public record CalibrationProviderReply(
    String text, int inputTokens, int outputTokens, String providerFingerprint, Consumer<Boolean> validation) {
  /** Compatibility for callers without durable observation.
   * @param textParam response
   * @param inputParam input count
   * @param outputParam output count
   * @param fingerprintParam fingerprint */
  public CalibrationProviderReply(String textParam, int inputParam, int outputParam, String fingerprintParam) {
    this(textParam, inputParam, outputParam, fingerprintParam, null);
  }

  /** Runs the existing academic parser and refines the same physical attempt.
   * @param parser existing parser, without changing academic rules
   * @param <T> parsed scores
   * @return original parsed result */
  public <T> T parsed(Supplier<T> parser) {
    T result;
    try {
      result = parser.get();
    } catch (IllegalArgumentException invalid) {
      try {
        refine(false);
      } catch (RuntimeException persistence) {
        invalid.addSuppressed(persistence);
      }
      throw invalid;
    }
    refine(true);
    return result;
  }

  private void refine(boolean valid) {
    if (validation != null) {
      validation.accept(valid);
    }
  }
}
