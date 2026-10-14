package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

public record RubricPackResponse(UUID id, @JsonProperty("family_id") UUID familyId, int version,
    String name, String state, long revision, List<RubricCustomDimensionDto> dimensions) {
  /**
   * Convierte un resultado de aplicación en respuesta HTTP.
   * @param source versión de pack
   * @return respuesta serializable
   */
  public static RubricPackResponse from(PackVersion source) {
    return new RubricPackResponse(source.id(), source.familyId(), source.version(), source.name(),
        source.state(), source.revision(), source.dimensions().stream()
            .map(RubricCustomDimensionDto::from).toList());
  }
}
