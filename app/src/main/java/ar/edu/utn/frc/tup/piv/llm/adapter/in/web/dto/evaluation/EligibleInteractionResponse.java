package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.service.EligibleInteractionsService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

// Interacción elegible para golden set en el contrato HTTP, en snake_case.
public record EligibleInteractionResponse(
    UUID id,
    String preview,
    @JsonProperty("external_challenge_id") String externalChallengeId,
    String statement) {

  /** @param summary resumen de interacción elegible del servicio
   * @return el DTO de frontera equivalente */
  public static EligibleInteractionResponse from(
      EligibleInteractionsService.EligibleInteractionSummary summary) {
    return new EligibleInteractionResponse(
        summary.id(), summary.preview(), summary.externalChallengeId(), summary.statement());
  }
}
