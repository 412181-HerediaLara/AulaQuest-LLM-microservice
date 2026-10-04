package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Frontera HTTP en snake_case de {@link CourseGoldenSetVersion}: versiones de
 * golden set de curso sin exponer el tipo de {@code domain}. */
public record CourseGoldenSetVersionResponse(
    UUID id,
    @JsonProperty("family_id") UUID familyId,
    int version,
    String state,
    @JsonProperty("based_on_version_id") UUID basedOnVersionId) {

  /** @param source versión de dominio
   * @return el DTO de frontera equivalente */
  public static CourseGoldenSetVersionResponse from(CourseGoldenSetVersion source) {
    return new CourseGoldenSetVersionResponse(
        source.id(), source.familyId(), source.version(), source.state(),
        source.basedOnVersionId());
  }
}
