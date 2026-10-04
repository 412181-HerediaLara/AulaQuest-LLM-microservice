package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.application.service.SyntheticGoldenSetProposalService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** Frontera HTTP en snake_case de un caso sintético propuesto; espejo de
 * {@code SyntheticGoldenSetProposalService.SyntheticCaseProposal}. */
public record SyntheticCaseProposalResponse(
    UUID id,
    JsonNode transcript,
    JsonNode challengeContext,
    String author,
    @JsonProperty("review_state") String reviewState) {

  /** @param source caso sintético interno
   * @return el DTO de frontera equivalente */
  public static SyntheticCaseProposalResponse from(
      SyntheticGoldenSetProposalService.SyntheticCaseProposal source) {
    return new SyntheticCaseProposalResponse(
        source.id(),
        source.transcript(),
        source.challengeContext(),
        source.author(),
        source.reviewState());
  }
}
