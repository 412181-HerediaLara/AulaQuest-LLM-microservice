package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import com.fasterxml.jackson.annotation.JsonProperty;

// DTO de frontera HTTP para RubricDraftService.Anchor; componentes en snake_case.
public record PresetAnchorResponse(
    String behavior,
    @JsonProperty("reference_score") Integer referenceScore,
    String example) {

  /**
   * @param anchor ancla de referencia de una dimensión.
   * @return el DTO de frontera con los nombres de cable en snake_case, o {@code null}.
   */
  public static PresetAnchorResponse from(RubricDraftService.Anchor anchor) {
    return anchor == null
        ? null
        : new PresetAnchorResponse(anchor.behavior(), anchor.referenceScore(), anchor.example());
  }
}
