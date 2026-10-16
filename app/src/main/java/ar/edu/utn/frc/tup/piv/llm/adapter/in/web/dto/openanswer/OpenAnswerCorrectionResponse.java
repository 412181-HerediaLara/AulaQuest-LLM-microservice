package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// Sugerencia de corrección en snake_case. correct no es una nota: el docente
// confirma siempre. coverage no viaja cuando no hay material (NO_SUPPORT).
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
    @JsonProperty("corrector_version") String correctorVersion) {

  /** @param result resultado del caso de uso
   * @return la respuesta HTTP */
  public static OpenAnswerCorrectionResponse from(OpenAnswerCorrectionResult result) {
    var verdict = result.verdict();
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
        result.correctorVersion());
  }
}
