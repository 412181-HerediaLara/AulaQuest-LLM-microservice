package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// Sugerencia de corrección en snake_case. correct y score no son notas: el
// docente confirma siempre. coverage no viaja cuando no hay material
// (NO_SUPPORT); ai_outcome no viaja en una respuesta guardada antes de la
// 4.15.0, y score, justification, prompt_version y model, solo con la IA
// aplicada. justification es solo para el docente.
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
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("score") Double score,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("justification") String justification,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("prompt_version") String promptVersion,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("model") String model) {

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
        evaluation == null ? null : evaluation.score(),
        evaluation == null ? null : evaluation.justification(),
        evaluation == null ? null : evaluation.promptVersion(),
        evaluation == null ? null : evaluation.model());
  }
}
