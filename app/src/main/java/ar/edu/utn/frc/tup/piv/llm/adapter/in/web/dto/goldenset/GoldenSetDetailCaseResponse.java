package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

// Frontera HTTP en snake_case de un caso dentro de GoldenSetDetail (domain).
// Los campos editables usan los mismos nombres que el cuerpo de entrada del
// caso
// (GoldenSetCaseInputRequest), para que el detalle vuelva tal cual en un PATCH.
public record GoldenSetDetailCaseResponse(
    UUID id,
    int order,
    JsonNode transcript,
    @JsonProperty("reference_scores") JsonNode referenceScores,
    JsonNode challengeContext,
    JsonNode metadata,
    String author,
    @JsonProperty("review_state") String reviewState,
    @JsonProperty("score_justifications") JsonNode scoreJustifications,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("score_sources") JsonNode scoreSources,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("rehearsal_scores") JsonNode rehearsalScores,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("rehearsal_team") JsonNode rehearsalTeam) {

  /** @param source caso de detalle de dominio
   * @return el DTO de frontera equivalente */
  public static GoldenSetDetailCaseResponse from(GoldenSetDetail.CaseItem source) {
    return new GoldenSetDetailCaseResponse(
        source.id(), source.order(), source.transcript(), source.referenceScores(),
        source.challengeContext(), source.metadata(), source.author(), source.reviewState(),
        source.scoreJustifications(), source.scoreSources(), source.rehearsalScores(), source.rehearsalTeam());
  }
}
