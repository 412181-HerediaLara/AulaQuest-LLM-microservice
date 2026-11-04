package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// Frontera HTTP en snake_case de CourseGoldenSetView (domain) con sus casos.
public record CourseGoldenSetViewResponse(
    UUID id,
    @JsonProperty("family_id") UUID familyId,
    String name,
    int version,
    String state,
    @JsonProperty("based_on_version_id") UUID basedOnVersionId,
    List<GoldenSetCaseSummaryResponse> cases,
    @JsonProperty("created_at") OffsetDateTime createdAt,
    @JsonProperty("created_by_user_id") UUID createdByUserId,
    @JsonProperty("prepared_for_rubric_version_id") UUID preparedForRubricVersionId,
    @JsonProperty("prepared_dimension_keys") List<String> preparedDimensionKeys) {

  /** @param source vista de dominio
   * @return el DTO de frontera equivalente */
  public static CourseGoldenSetViewResponse from(CourseGoldenSetView source) {
    return new CourseGoldenSetViewResponse(
        source.id(),
        source.familyId(),
        source.name(),
        source.version(),
        source.state(),
        source.basedOnVersionId(),
        source.cases() == null
            ? null
            : source.cases().stream().map(GoldenSetCaseSummaryResponse::from).toList(),
        source.createdAt(),
        source.createdByUserId(),
        source.preparedForRubricVersionId(),
        source.preparedDimensionKeys());
  }
}
