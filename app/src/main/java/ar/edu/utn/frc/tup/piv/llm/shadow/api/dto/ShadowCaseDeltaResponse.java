package ar.edu.utn.frc.tup.piv.llm.shadow.api.dto;

import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowMetrics;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Caso más divergente de una corrida shadow expuesto en el contrato HTTP. */
public record ShadowCaseDeltaResponse(
    @JsonProperty("source_ref") String sourceRef,
    @JsonProperty("baseline_final") double baselineFinal,
    @JsonProperty("candidate_final") double candidateFinal,
    double delta) {

  /** @param caseDelta caso de dominio a exponer
   * @return el DTO de frontera con nombres de cable snake_case */
  public static ShadowCaseDeltaResponse from(ShadowMetrics.CaseDelta caseDelta) {
    return new ShadowCaseDeltaResponse(
        caseDelta.sourceRef(), caseDelta.baselineFinal(), caseDelta.candidateFinal(), caseDelta.delta());
  }
}
