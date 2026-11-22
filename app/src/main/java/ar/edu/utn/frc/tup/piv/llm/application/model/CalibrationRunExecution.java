package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Immutable application data required to execute a calibration run.
 * @param run run identity and deployment
 * @param content rubric content and evaluation cases
 * @param scoring rubric weights
 * @param inference inference settings
 */
public record CalibrationRunExecution(RunContext run, Content content, Scoring scoring,
    Inference inference) {
  /** Returns the course that owns this run.
   * @return course identifier
   */
  public UUID courseId() {
    return run.identity().courseId();
  }

  /** Run and deployment context.
   * @param identity run identity
   * @param deployment selected deployment
   */
  public record RunContext(CalibrationRun identity, CalibrationDeployment deployment) { }

  /** Run identity relevant to execution.
   * @param id run identifier
   * @param courseId course identifier
   * @param stage run stage
   */
  public record CalibrationRun(UUID id, UUID courseId, String stage) { }

  /** Selected model deployment.
   * @param id deployment identifier
   * @param credentialId provider credential identifier
   * @param providerKey provider key
   * @param modelId model identifier
   */
  public record CalibrationDeployment(UUID id, UUID credentialId, String providerKey, String modelId) { }

  /** Rubric and cases evaluated by the run.
   * @param rubric rubric definition
   * @param rubricKind rubric format
   * @param userPrompt evaluator prompt
   * @param dimensionKeys dynamic dimensions
   * @param cases cases to evaluate
   */
  public record Content(String rubric, String rubricKind, String userPrompt,
      List<String> dimensionKeys, List<CalibrationCase> cases) { }

  /** Rubric scoring weights.
   * @param weights rubric weights
   * @param dynamicWeights modular rubric weights
   * @param anchorScores anchor reference scores per dimension, ascending
   */
  public record Scoring(Map<Dimension, Integer> weights, Map<String, BigDecimal> dynamicWeights,
      Map<String, List<Integer>> anchorScores) {
    /** Scoring without anchor scores.
     * @param weightsParam rubric weights
     * @param dynamicParam modular rubric weights
     */
    public Scoring(Map<Dimension, Integer> weightsParam, Map<String, BigDecimal> dynamicParam) {
      this(weightsParam, dynamicParam, Map.of());
    }
  }

  /** Inference options for the run.
   * @param seed inference seed
   */
  public record Inference(Long seed) { }

  /** Golden set case and its reference scores.
   * @param id case identifier
   * @param transcript transcript data
   * @param challengeContext challenge context
   * @param humanScores reference scores
   * @param dynamicHumanScores modular reference scores
   */
  public record CalibrationCase(UUID id, JsonNode transcript, JsonNode challengeContext,
      Map<Dimension, Integer> humanScores, Map<String, Integer> dynamicHumanScores) { }

  /** Effective profile captured when a run was created.
   * @param profileHash profile hash
   * @param canonicalContent canonical profile content
   */
  public record EffectiveProfile(String profileHash, String canonicalContent) { }
}
