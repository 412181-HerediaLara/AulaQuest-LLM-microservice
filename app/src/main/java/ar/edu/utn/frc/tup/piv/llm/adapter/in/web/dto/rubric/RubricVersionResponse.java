package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

// Versión de rúbrica expuesta por HTTP con nombres de cable snake_case.
public record RubricVersionResponse(
    UUID id,
    @JsonProperty("family_id") UUID familyId,
    int version,
    String name,
    String state,
    long revision,
    @JsonProperty("template_origin_version_id") UUID templateOriginVersionId,
    List<RubricDimensionView> dimensions) {

  /** @param version versión interna a exponer
   * @return el DTO de frontera */
  public static RubricVersionResponse from(RubricDraftService.RubricVersion version) {
    return new RubricVersionResponse(
        version.id(),
        version.familyId(),
        version.version(),
        version.name(),
        version.state(),
        version.revision(),
        version.templateOriginVersionId(),
        version.dimensions() == null
            ? null
            : version.dimensions().stream().<RubricDimensionView>map(RubricDimensionDto::from).toList());
  }

  /** @param detail versión con sus dimensiones de clave libre, si las tiene
   * @return el DTO de frontera; bundle o pack exponen sus dimensiones con niveles */
  public static RubricVersionResponse from(RubricDraftService.RubricDetail detail) {
    var base = from(detail.version());
    if (detail.customDimensions().isEmpty()) {
      return base;
    }
    return new RubricVersionResponse(base.id(), base.familyId(), base.version(), base.name(), base.state(),
        base.revision(), base.templateOriginVersionId(),
        detail.customDimensions().stream().<RubricDimensionView>map(RubricCustomDimensionDto::from).toList());
  }
}
