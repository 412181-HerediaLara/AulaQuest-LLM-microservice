package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import java.math.BigDecimal;

// DTO de frontera HTTP para RubricDraftService.DimensionCustomInput; componentes en snake_case.
public record PresetDimensionResponse(
    String key,
    String label,
    String criterion,
    PresetAnchorsResponse anchors,
    BigDecimal weight) {

  /**
   * @param dimension dimensión libre de una rúbrica modular.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static PresetDimensionResponse from(RubricDraftService.DimensionCustomInput dimension) {
    return new PresetDimensionResponse(
        dimension.key(),
        dimension.label(),
        dimension.criterion(),
        PresetAnchorsResponse.from(dimension.anchors()),
        dimension.weight());
  }
}
