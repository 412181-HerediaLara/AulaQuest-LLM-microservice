package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver;
import java.math.BigDecimal;

// Dimensión efectiva de un overlay de rúbrica con nombres de cable snake_case.
public record EffectiveDimensionResponse(
    String key,
    String label,
    String criterion,
    RubricAnchorsDto anchors,
    BigDecimal weight,
    EffectiveRubricResolver.EffectiveDimension.Origin origin) {

  /** @param dimension dimensión efectiva interna a exponer
   * @return el DTO de frontera */
  public static EffectiveDimensionResponse from(
      EffectiveRubricResolver.EffectiveDimension dimension) {
    return new EffectiveDimensionResponse(
        dimension.key(),
        dimension.label(),
        dimension.criterion(),
        RubricAnchorsDto.from(dimension.anchors()),
        dimension.weight(),
        dimension.origin());
  }
}
