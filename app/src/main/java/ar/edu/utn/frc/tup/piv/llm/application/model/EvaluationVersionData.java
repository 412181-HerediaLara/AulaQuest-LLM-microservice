package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

// Rubric version, rubric type, provider, model version, prompt digest, policy
// version and the calibration run that governed the evaluation (null for the
// institutional rubric). `//` and not Javadoc: PMD CommentSize.
public record EvaluationVersionData(
    UUID rubricVersionId,
    String rubricKind,
    String provider,
    String modelVersionId,
    String promptVersion,
    String policyVersion,
    UUID calibrationRunId) {

  /** @param rubricVersionIdParam rubric version identifier
   * @param rubricKindParam rubric type
   * @param providerParam provider name
   * @param modelVersionIdParam model version
   * @param promptVersionParam prompt digest
   * @param policyVersionParam evaluation policy version */
  public EvaluationVersionData(UUID rubricVersionIdParam, String rubricKindParam, String providerParam,
      String modelVersionIdParam, String promptVersionParam, String policyVersionParam) {
    this(rubricVersionIdParam, rubricKindParam, providerParam, modelVersionIdParam, promptVersionParam,
        policyVersionParam, null);
  }
}
