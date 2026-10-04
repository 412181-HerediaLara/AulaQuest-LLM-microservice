package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;

// Conjunto de anclas baja/media/alta de una dimensión con nombres de cable snake_case.
public record RubricAnchorsDto(
    RubricAnchorDto low,
    RubricAnchorDto medium,
    RubricAnchorDto high) {

  /** @param anchors anclas internas a exponer
   * @return el DTO de frontera, o {@code null} si las anclas son nulas */
  public static RubricAnchorsDto from(RubricDraftService.Anchors anchors) {
    if (anchors == null) {
      return null;
    }
    return new RubricAnchorsDto(
        RubricAnchorDto.from(anchors.low()),
        RubricAnchorDto.from(anchors.medium()),
        RubricAnchorDto.from(anchors.high()));
  }

  /** @return las anclas internas equivalentes */
  public RubricDraftService.Anchors toCommand() {
    return new RubricDraftService.Anchors(
        low == null ? null : low.toCommand(),
        medium == null ? null : medium.toCommand(),
        high == null ? null : high.toCommand());
  }
}
