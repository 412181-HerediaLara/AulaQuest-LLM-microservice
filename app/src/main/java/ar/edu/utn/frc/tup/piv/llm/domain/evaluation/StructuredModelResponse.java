package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.util.Map;
import java.util.Objects;

/** Fully validated structured scores returned by an evaluator model.
 * @param schemaVersion accepted output schema version
 * @param profileHash SHA-256 of the profile snapshot used for evaluation
 * @param scores complete score by active evaluation unit
 */
public record StructuredModelResponse(
    String schemaVersion, String profileHash, Map<String, Integer> scores) {
  /** Maximum score per active evaluation unit. */
  private static final int MAX_SCORE = 100;
  /** Creates an immutable response containing complete, validated unit scores. */
  public StructuredModelResponse {
    if (!"1.0".equals(schemaVersion)) {
      throw new IllegalArgumentException("Unsupported structured response schema");
    }
    if (profileHash == null || !profileHash.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("Profile hash must be lowercase SHA-256 hex");
    }
    Objects.requireNonNull(scores, "scores");
    scores = Map.copyOf(scores);
    if (scores.isEmpty() || scores.entrySet().stream().anyMatch(entry ->
        entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null
            || entry.getValue() < 0 || entry.getValue() > MAX_SCORE)) {
      throw new IllegalArgumentException("Scores must contain nonblank units in range 0..100");
    }
  }
}
