package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** Sugerencias del buscador del corpus.
 * @param cases hasta 10 casos que contienen lo escrito
 * @param categories hasta 10 categorías que contienen lo escrito */
public record ModerationCorpusSuggestionsResponse(
    @JsonProperty("cases") List<CaseSuggestion> cases,
    @JsonProperty("categories") List<String> categories) {

  /** Un caso sugerido.
   * @param id identificador del caso
   * @param caseRef referencia legible: c-001, g-001...
   * @param dataset CALIBRATION o GOLDEN
   * @param category categoría del corpus
   * @param snippet comienzo del mensaje, de hasta 120 caracteres */
  public record CaseSuggestion(
      @JsonProperty("id") UUID id,
      @JsonProperty("case_ref") String caseRef,
      @JsonProperty("dataset") String dataset,
      @JsonProperty("category") String category,
      @JsonProperty("snippet") String snippet) {
  }
}
