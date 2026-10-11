package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Categorías del corpus con su severidad y cantidad de casos.
 * @param items una fila por categoría */
public record ModerationCorpusCategoriesResponse(
    @JsonProperty("items") List<Item> items) {

  /** Una categoría.
   * @param category nombre de la categoría
   * @param severity LOW, MEDIUM o HIGH
   * @param isProtected si nunca puede quedar en severidad baja
   * @param calibrationCases casos del set de calibración
   * @param goldenCases casos del golden set */
  public record Item(
      @JsonProperty("category") String category,
      @JsonProperty("severity") String severity,
      @JsonProperty("protected") boolean isProtected,
      @JsonProperty("calibration_cases") long calibrationCases,
      @JsonProperty("golden_cases") long goldenCases) {
  }
}
