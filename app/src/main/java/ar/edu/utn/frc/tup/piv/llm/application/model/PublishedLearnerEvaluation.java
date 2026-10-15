package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Published evaluation data visible to its learner.
 * @param identity learner and attempt identity
 * @param result published score and rubric data
 * @param transcriptJson original transcript snapshot
 * @param justifications safe dimension explanations
 * @param dimensions learner-visible dimension scores */
public record PublishedLearnerEvaluation(
    Identity identity,
    Result result,
    String transcriptJson,
    Map<String, String> justifications,
    List<Dimension> dimensions) {
  /** Copies learner-visible collections. */
  public PublishedLearnerEvaluation {
    Objects.requireNonNull(identity);
    Objects.requireNonNull(result);
    justifications = Map.copyOf(justifications);
    dimensions = List.copyOf(dimensions);
  }

  /** @return published evaluation identifier */
  public UUID id() {
    return identity.id();
  }

  /** @return evaluated attempt identifier */
  public UUID attemptId() {
    return identity.attemptId();
  }

  /** @return evaluated learner identifier */
  public UUID learnerId() {
    return identity.learnerId();
  }

  /** @return owning course cohort */
  public UUID courseCohortId() {
    return identity.courseCohortId();
  }

  /** @return overall published score */
  public int score() {
    return result.score();
  }

  /** @return rubric version identifier */
  public UUID rubricVersionId() {
    return result.rubricVersionId();
  }

  /** @return publication time */
  public Instant createdAt() {
    return result.createdAt();
  }

  /** Identity shared by the published score and its attempt.
   * @param id evaluation identifier
   * @param attemptId evaluated attempt
   * @param learnerId evaluated learner
   * @param courseCohortId owning cohort */
  public record Identity(UUID id, UUID attemptId, UUID learnerId, UUID courseCohortId) { }

  /** Score summary tied to the rubric version.
   * @param score overall score
   * @param rubricVersionId rubric version identifier
   * @param createdAt publication time */
  public record Result(int score, UUID rubricVersionId, Instant createdAt) { }

  /** @param dimensionKey dimension identifier
   * @param label learner-visible dimension name
   * @param weight rubric weight
   * @param score published dimension score */
  public record Dimension(String dimensionKey, String label, BigDecimal weight, int score) { }
}
