package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.math.BigDecimal;

// Dimensión institucional de una rúbrica (clave del enum) en snake_case.
public record RubricDimensionDto(
    Dimension key,
    String label,
    String criterion,
    RubricAnchorsDto anchors,
    BigDecimal weight) implements RubricDimensionView {

  /** @param dimension dimensión interna a exponer
   * @return el DTO de frontera */
  public static RubricDimensionDto from(RubricDraftService.DimensionInput dimension) {
    return new RubricDimensionDto(
        dimension.key(),
        dimension.label(),
        dimension.criterion(),
        RubricAnchorsDto.from(dimension.anchors()),
        dimension.weight());
  }

  /** @return la dimensión interna equivalente */
  public RubricDraftService.DimensionInput toCommand() {
    return new RubricDraftService.DimensionInput(
        key, label, criterion, anchors == null ? null : anchors.toCommand(), weight);
  }
}
