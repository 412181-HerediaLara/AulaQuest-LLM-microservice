package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

// Frontera HTTP en snake_case de GoldenSetDetail (domain) con sus casos.
public record GoldenSetDetailResponse(
    UUID id,
    @JsonProperty("family_id") UUID familyId,
    String name,
    int version,
    String state,
    @JsonProperty("based_on_version_id") UUID basedOnVersionId,
    List<GoldenSetDetailCaseResponse> cases,
    @JsonProperty("prepared_for_rubric_version_id") UUID preparedForRubricVersionId,
    @JsonProperty("prepared_dimension_keys") List<String> preparedDimensionKeys,
    @JsonProperty("level_coverage") @JsonInclude(JsonInclude.Include.NON_NULL)
    LevelCoverageResponse levelCoverage) {

  /** @param source detalle de dominio
   * @return el DTO equivalente; level_coverage solo si se calculó */
  public static GoldenSetDetailResponse from(GoldenSetDetail source) {
    return new GoldenSetDetailResponse(
        source.id(),
        source.familyId(),
        source.name(),
        source.version(),
        source.state(),
        source.basedOnVersionId(),
        source.cases() == null
            ? null
            : source.cases().stream().map(GoldenSetDetailCaseResponse::from).toList(),
        source.preparedForRubricVersionId(),
        source.preparedDimensionKeys(),
        source.levelCoverage() == null ? null : LevelCoverageResponse.from(source.levelCoverage()));
  }
}
