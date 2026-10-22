package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.application.service.SyntheticGoldenSetProposalService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;

// Frontera HTTP en snake_case de un caso sintetico propuesto (application). El
// golden set asistido suma suggestion: notas que el docente confirma o edita.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SyntheticCaseProposalResponse(
    UUID id,
    JsonNode transcript,
    JsonNode challengeContext,
    String author,
    @JsonProperty("review_state") String reviewState,
    Suggestion suggestion) {

  /** @param source caso sintético interno
   * @return el DTO de frontera equivalente */
  public static SyntheticCaseProposalResponse from(
      SyntheticGoldenSetProposalService.SyntheticCaseProposal source) {
    return new SyntheticCaseProposalResponse(
        source.id(),
        source.transcript(),
        source.challengeContext(),
        source.author(),
        source.reviewState(),
        null);
  }

  /** @param targetLevel ancla buscada: LOW, MEDIUM o HIGH
   * @param referenceScores nota sugerida por dimensión
   * @param scoreJustifications por qué cada nota
   * @param generatorVersion versión de la plantilla
   * @param modelId modelo que lo generó */
  public record Suggestion(
      @JsonProperty("target_level") String targetLevel,
      @JsonProperty("reference_scores") Map<String, Integer> referenceScores,
      @JsonProperty("score_justifications") Map<String, String> scoreJustifications,
      @JsonProperty("generator_version") String generatorVersion,
      @JsonProperty("model_id") String modelId) { }
}
