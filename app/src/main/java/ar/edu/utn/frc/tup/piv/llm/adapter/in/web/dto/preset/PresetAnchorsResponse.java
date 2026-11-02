package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;

// DTO de frontera HTTP para RubricDraftService.Anchors; componentes en
// snake_case.
public record PresetAnchorsResponse(
    PresetAnchorResponse low,
    PresetAnchorResponse medium,
    PresetAnchorResponse high) {

  /**
   * @param anchors anclas de referencia de una dimensión.
   * @return el DTO de frontera, o {@code null}.
   */
  public static PresetAnchorsResponse from(RubricDraftService.Anchors anchors) {
    return anchors == null
        ? null
        : new PresetAnchorsResponse(
            PresetAnchorResponse.from(anchors.low()),
            PresetAnchorResponse.from(anchors.medium()),
            PresetAnchorResponse.from(anchors.high()));
  }
}
