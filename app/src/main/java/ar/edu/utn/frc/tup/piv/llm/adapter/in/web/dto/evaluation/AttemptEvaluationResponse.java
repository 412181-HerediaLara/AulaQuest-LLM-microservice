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
    int score,
    @JsonProperty("current_score") Integer currentScore,
    @JsonProperty("rubric_version_id") UUID rubricVersionId,
    @JsonProperty("evaluated_at") Instant evaluatedAt,
    JsonNode transcript,
    List<DimensionResponse> dimensions) {

  /** @param evaluation vista de evaluación del alumno
   * @return el DTO de frontera equivalente */
  public static AttemptEvaluationResponse from(LearnerEvaluation evaluation) {
    return new AttemptEvaluationResponse(
        evaluation.attemptId(),
        evaluation.courseCohortId(),
        evaluation.summary().score(),
        evaluation.summary().currentScore(),
        evaluation.summary().rubricVersionId(),
        evaluation.summary().evaluatedAt(),
        evaluation.transcript(),
        evaluation.dimensions().stream().map(DimensionResponse::from).toList());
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
