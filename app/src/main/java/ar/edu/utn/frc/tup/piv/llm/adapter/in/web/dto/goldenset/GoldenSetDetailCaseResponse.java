package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** Frontera HTTP en snake_case de un caso dentro de {@link GoldenSetDetail};
 * espejo de {@code GoldenSetDetail.CaseItem}. */
public record GoldenSetDetailCaseResponse(
    UUID id,
    int order,
    JsonNode transcript,
    @JsonProperty("reference_scores") JsonNode referenceScores) {

  /** @param source caso de detalle de dominio
   * @return el DTO de frontera equivalente */
  public static GoldenSetDetailCaseResponse from(GoldenSetDetail.CaseItem source) {
    return new GoldenSetDetailCaseResponse(
        source.id(), source.order(), source.transcript(), source.referenceScores());
  }
}
