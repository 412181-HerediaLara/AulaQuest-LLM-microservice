package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.List;
import java.util.UUID;

/** @param id published evaluation identifier
 * @param learnerId evaluated learner
 * @param courseCohortId owning course cohort
 * @param rubricVersionId rubric version used
 * @param score original overall score
 * @param dimensions original dimension scores */
public record PublishedEvaluationForCorrection(
    UUID id,
    UUID learnerId,
    UUID courseCohortId,
    UUID rubricVersionId,
    int score,
    List<DimensionScore> dimensions) {
  /** Copies the dimension snapshot. */
  public PublishedEvaluationForCorrection {
    dimensions = List.copyOf(dimensions);
  }

  /** @param dimensionKey dimension identifier
   * @param displayOrder configured presentation order
   * @param score original dimension score
   * @param weight percentage weight in the total, or {@code null} */
  public record DimensionScore(
      String dimensionKey, int displayOrder, int score, java.math.BigDecimal weight) {
    /** Dimension whose weight is unknown, so its total cannot be recomputed.
     * @param keyParam dimension identifier
     * @param orderParam configured presentation order
     * @param scoreParam original dimension score */
    public DimensionScore(String keyParam, int orderParam, int scoreParam) {
      this(keyParam, orderParam, scoreParam, null);
    }
  }
}
