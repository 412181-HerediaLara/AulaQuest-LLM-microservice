package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import java.math.BigDecimal;

// Dimensión custom (clave libre) de una rúbrica en snake_case.
public record RubricCustomDimensionDto(
    String key,
    String label,
    String criterion,
    RubricAnchorsDto anchors,
    BigDecimal weight) implements RubricDimensionView {

  /** @param dimension dimensión custom interna a exponer
   * @return el DTO de frontera */
  public static RubricCustomDimensionDto from(RubricDraftService.DimensionCustomInput dimension) {
    return new RubricCustomDimensionDto(
        dimension.key(),
        dimension.label(),
        dimension.criterion(),
        RubricAnchorsDto.from(dimension.anchors()),
        dimension.weight());
  }

  /** @return la dimensión custom interna equivalente */
  public RubricDraftService.DimensionCustomInput toCommand() {
    return new RubricDraftService.DimensionCustomInput(
        key, label, criterion, anchors == null ? null : anchors.toCommand(), weight);
  }
}
