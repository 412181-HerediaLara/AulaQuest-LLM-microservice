package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import com.fasterxml.jackson.annotation.JsonProperty;

// Ancla de referencia de una dimensión de rúbrica con nombres de cable
// snake_case.
public record RubricAnchorDto(
    String behavior,
    @JsonProperty("reference_score") Integer referenceScore,
    String example) {

  /** @param anchor ancla interna a exponer
   * @return el DTO de frontera, o {@code null} si el ancla es nula */
  public static RubricAnchorDto from(RubricDraftService.Anchor anchor) {
    return anchor == null
        ? null
        : new RubricAnchorDto(anchor.behavior(), anchor.referenceScore(), anchor.example());
  }

  /** @return el ancla interna equivalente */
  public RubricDraftService.Anchor toCommand() {
    return new RubricDraftService.Anchor(behavior, referenceScore, example);
  }
}
