package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.util.Map;

/** Deterministic, non-authoritative context budget calculation.
 * @param model model identifier
 * @param estimatedTokens estimated count
 * @param limitTokens configured limit
 * @param components component counts
 * @param exactTokenizer whether provider encoding was exact */
public record SkillContextBudget(String model, long estimatedTokens, long limitTokens,
    Map<String, Long> components, boolean exactTokenizer) {
  /** Validates budget invariants. */
  public SkillContextBudget {
    if (estimatedTokens < 0 || limitTokens < 1) {
      throw new IllegalArgumentException("Context budget values are invalid");
    }
  }

  /** @return whether the estimate is within the configured limit */
  public boolean withinLimit() {
    return estimatedTokens <= limitTokens;
  }
}
