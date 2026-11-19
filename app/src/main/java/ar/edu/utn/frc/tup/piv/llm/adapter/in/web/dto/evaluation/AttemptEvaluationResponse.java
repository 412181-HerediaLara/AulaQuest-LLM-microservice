package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.LearnerEvaluation;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

// Nota del intento del alumno expuesta en el contrato HTTP, en snake_case.
public record AttemptEvaluationResponse(
    @JsonProperty("attempt_id") UUID attemptId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    Integer score,
    @JsonProperty("current_score") Integer currentScore,
    @JsonProperty("rubric_version_id") UUID rubricVersionId,
    @JsonProperty("evaluated_at") Instant evaluatedAt,
    JsonNode transcript,
    List<DimensionResponse> dimensions,
    @JsonProperty("review_state") String reviewState) {

  /** @param evaluation vista de evaluación del alumno
   * @return el DTO de frontera equivalente */
  public static AttemptEvaluationResponse from(LearnerEvaluation evaluation) {
    if (evaluation.reviewState() != null) {
      // Nota retenida: ni nota, ni transcripción, ni desglose (ni vacíos).
      return new AttemptEvaluationResponse(
          evaluation.attemptId(),
          evaluation.courseCohortId(),
          null,
          null,
          null,
          null,
          null,
          null,
          evaluation.reviewState());
    }
    return new AttemptEvaluationResponse(
        evaluation.attemptId(),
        evaluation.courseCohortId(),
        evaluation.summary().score(),
        evaluation.summary().currentScore(),
        evaluation.summary().rubricVersionId(),
        evaluation.summary().evaluatedAt(),
        evaluation.transcript(),
        evaluation.dimensions().stream().map(DimensionResponse::from).toList(),
        null);
  }

  // Desglose por dimensión del contrato HTTP; sus nombres ya son snake_case.
  public record DimensionResponse(
      String key, String label, BigDecimal weight, int score, String justification) {

    static DimensionResponse from(LearnerEvaluation.Dimension dimension) {
      return new DimensionResponse(
          dimension.key(),
          dimension.label(),
          dimension.weight(),
          dimension.score(),
          dimension.justification());
    }
  }
}
