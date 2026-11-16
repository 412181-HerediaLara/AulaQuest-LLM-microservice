package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionResult;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.CriterionScore;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PenaltyScore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;

// Sugerencia de corrección en snake_case. correct y score no son notas: el
// docente confirma siempre. coverage no viaja cuando no hay material
// (NO_SUPPORT); ai_outcome no viaja en una respuesta guardada antes de la
// 4.15.0, y score, justification, prompt_version y model, solo con la IA
// aplicada. justification es solo para el docente. criteria_scores viaja
// solo con la IA aplicada sobre una rúbrica con criterios (4.36.0).
// unavailable_reason viaja solo con ai_outcome UNAVAILABLE cuando lo cortó la
// política de la organización (4.70.0).
// rubric_score y penalty_scores, solo con la IA aplicada y penalizaciones en
// el pedido (4.80.0); ahí score es el neto, ya descontado.
public record OpenAnswerCorrectionResponse(
    @JsonProperty("correct") boolean correct,
    @JsonProperty("needs_review") boolean needsReview,
    @JsonProperty("review_reason") String reviewReason,
    @JsonProperty("correction_path") String correctionPath,
    @JsonProperty("reference_kind") String referenceKind,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("coverage") Double coverage,
    @JsonProperty("matched_terms") List<String> matchedTerms,
    @JsonProperty("missing_terms") List<String> missingTerms,
    @JsonProperty("suspect_answer") boolean suspectAnswer,
    @JsonProperty("corrector_version") String correctorVersion,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("ai_outcome") String aiOutcome,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("unavailable_reason") String unavailableReason,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("score") Double score,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("justification") String justification,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("prompt_version") String promptVersion,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("model") String model,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("criteria_scores")
    List<CriterionScoreResponse> criteriaScores,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("rubric_score") Double rubricScore,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("penalty_scores")
    List<PenaltyScoreResponse> penaltyScores) {

  /** @param result resultado del caso de uso
   * @return la respuesta HTTP */
  public static OpenAnswerCorrectionResponse from(OpenAnswerCorrectionResult result) {
    var verdict = result.verdict();
    var evaluation = result.evaluation();
    return new OpenAnswerCorrectionResponse(
        verdict.correct(),
        verdict.needsReview(),
        verdict.reason().name(),
        result.path().name(),
        result.referenceKind().name(),
        verdict.coverage(),
        verdict.matchedTerms(),
        verdict.missingTerms(),
        result.suspectAnswer(),
        result.correctorVersion(),
        result.aiOutcome() == null ? null : result.aiOutcome().name(),
        result.unavailableReason(),
        evaluation == null ? null : evaluation.score(),
        evaluation == null ? null : evaluation.justification(),
        evaluation == null ? null : evaluation.promptVersion(),
        evaluation == null ? null : evaluation.model(),
        evaluation == null || evaluation.criteria().isEmpty()
            ? null : evaluation.criteria().stream().map(CriterionScoreResponse::from).toList(),
        evaluation == null ? null : evaluation.rubricScore(),
        evaluation == null || evaluation.penalties().isEmpty()
            ? null : evaluation.penalties().stream().map(PenaltyScoreResponse::from).toList());
  }

  // Descuento de una penalización, solo para el docente (registro 2026-11-12).
  /** @param key penalización evaluada
   * @param name nombre visible
   * @param weight cuánto de la pregunta descuenta como máximo
   * @param breach cuánto no se cumplió, de 0 a 1
   * @param deduction lo descontado, fracción de la pregunta
   * @param justification por qué */
  public record PenaltyScoreResponse(
      @JsonProperty("key") String key,
      @JsonProperty("name") String name,
      @JsonProperty("weight") BigDecimal weight,
      @JsonProperty("breach") double breach,
      @JsonProperty("deduction") double deduction,
      @JsonProperty("justification") String justification) {

    static PenaltyScoreResponse from(PenaltyScore score) {
      return new PenaltyScoreResponse(score.key(), score.name(), score.weight(), score.breach(),
          score.deduction(), score.justification());
    }
  }

  // Puntaje de un criterio, solo para el docente (registro 2026-10-31).
  /** @param key criterio evaluado
   * @param name nombre visible
   * @param weight peso del criterio
   * @param score puntaje del criterio, de 0 a 1
   * @param justification por qué */
  public record CriterionScoreResponse(
      @JsonProperty("key") String key,
      @JsonProperty("name") String name,
      @JsonProperty("weight") BigDecimal weight,
      @JsonProperty("score") double score,
      @JsonProperty("justification") String justification) {

    static CriterionScoreResponse from(CriterionScore score) {
      return new CriterionScoreResponse(score.key(), score.name(), score.weight(), score.score(),
          score.justification());
    }
  }
}
