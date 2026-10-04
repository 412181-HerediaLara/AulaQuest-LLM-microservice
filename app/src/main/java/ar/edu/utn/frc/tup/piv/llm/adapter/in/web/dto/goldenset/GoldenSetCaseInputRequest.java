package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/** Frontera HTTP de entrada en snake_case para crear o actualizar un caso de
 * golden set; espejo de {@link GoldenSetCaseInput}. */
public record GoldenSetCaseInputRequest(
    JsonNode transcript,
    JsonNode challengeContext,
    JsonNode metadata,
    String author,
    @JsonProperty("reference_scores") JsonNode referenceScores,
    @JsonProperty("score_justifications") JsonNode scoreJustifications) {

  /** @return el caso de dominio con los valores del cuerpo HTTP. */
  public GoldenSetCaseInput toInput() {
    return new GoldenSetCaseInput(
        transcript, challengeContext, metadata, author, referenceScores, scoreJustifications);
  }
}
