package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** @param id optional evaluation identifier
 * @param attempt evaluated attempt and cohort
 * @param versions rubric and model versions
 * @param score overall score
 * @param createdAt evaluation time
 * @param dimensions scored rubric dimensions */
public record PublishedEvaluation(
    UUID id,
    EvaluationAttemptData attempt,
    EvaluationVersionData versions,
    int score,
    Instant createdAt,
    List<EvaluationDimensionData> dimensions) {
  /** @return identifier of the evaluated attempt */
  public UUID attemptId() {
    return attempt.attemptId();
  }

  /** @return cohort identifier */
  public UUID courseCohortId() {
    return attempt.courseCohortId();
  }

  /** @return learner identifier */
  public UUID learnerId() {
    return attempt.learnerId();
  }

  /** @return hash of the evaluated transcript */
  public String evaluatedContentHash() {
    return attempt.evaluatedContentHash();
  }

  /** @return rubric version identifier */
  public UUID rubricVersionId() {
    return versions.rubricVersionId();
  }

  /** @return kind of rubric applied */
  public String rubricKind() {
    return versions.rubricKind();
  }

  /** @return provider that evaluated the attempt */
  public String provider() {
    return versions.provider();
  }

  /** @return model version used */
  public String modelVersionId() {
    return versions.modelVersionId();
  }

  /** @return prompt digest used */
  public String promptVersion() {
    return versions.promptVersion();
  }

  /** @return evaluation policy version */
  public String policyVersion() {
    return versions.policyVersion();
  }
}
