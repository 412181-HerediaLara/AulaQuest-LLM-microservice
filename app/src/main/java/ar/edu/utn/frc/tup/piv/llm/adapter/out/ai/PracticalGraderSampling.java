package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import java.util.Locale;
import java.util.Set;

// Sampling the practical grader asks the provider for. A null component means
// "send nothing". `//` and not Javadoc: Checkstyle asks for one @param per
// component and PMD CommentSize caps Javadoc at 6 lines.
//  - temperature: sampling temperature in [0, 2], or null.
//  - seed: sampling seed, or null; it does not give exact determinism.
//  - reasoningEffort: low, medium or high, or null for the provider default.
public record PracticalGraderSampling(Double temperature, Long seed, String reasoningEffort) {
  /** Highest temperature the providers accept. */
  private static final double MAX_TEMPERATURE = 2.0;
  /** Reasoning efforts the providers accept. */
  private static final Set<String> EFFORTS = Set.of("low", "medium", "high");
  /** Nothing is sent. */
  public static final PracticalGraderSampling NONE = new PracticalGraderSampling(null, null, null);
  /** The final defaults (verified against OpenCode Go on 2026-11-17). */
  public static final PracticalGraderSampling DEFAULTS = new PracticalGraderSampling(0.1, 7L, "medium");

  /** Rejects values the providers would refuse. */
  public PracticalGraderSampling {
    if (temperature != null && (temperature < 0 || temperature > MAX_TEMPERATURE)) {
      throw new IllegalArgumentException("llm.inference.practical.temperature must be between 0 and 2");
    }
    if (reasoningEffort != null && !EFFORTS.contains(reasoningEffort)) {
      throw new IllegalArgumentException("llm.inference.practical.reasoning-effort must be low, medium or high");
    }
  }

  /** A blank text means "send nothing"; an invalid one stops the startup.
   * @param temperature configured temperature, or blank
   * @param seed configured seed, or blank
   * @param effort configured reasoning effort, or blank
   * @return the validated sampling
   * @throws IllegalArgumentException if a value is not valid */
  public static PracticalGraderSampling parse(String temperature, String seed, String effort) {
    try {
      return new PracticalGraderSampling(
          blank(temperature) ? null : Double.valueOf(temperature.trim()),
          blank(seed) ? null : Long.valueOf(seed.trim()),
          blank(effort) ? null : effort.trim().toLowerCase(Locale.ROOT));
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException(
          "llm.inference.practical.temperature and seed must be numbers", invalid);
    }
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }
}
