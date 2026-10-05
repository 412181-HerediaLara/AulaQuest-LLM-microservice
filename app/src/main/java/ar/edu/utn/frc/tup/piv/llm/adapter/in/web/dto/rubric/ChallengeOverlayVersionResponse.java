package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeRubricOverlayService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

// Versión de overlay de rúbrica por desafío con nombres de cable snake_case.
public record ChallengeOverlayVersionResponse(
    UUID id,
    @JsonProperty("family_id") UUID familyId,
    int version,
    String name,
    String state,
    long revision,
    @JsonProperty("rubric_kind") String rubricKind,
    @JsonProperty("user_prompt") String userPrompt,
    @JsonProperty("custom_dimensions") List<RubricCustomDimensionDto> customDimensions,
    @JsonProperty("baseline_version_id") UUID baselineVersionId) {

  /** @param version versión interna a exponer
   * @return el DTO de frontera */
  public static ChallengeOverlayVersionResponse from(
      ChallengeRubricOverlayService.ChallengeOverlayVersion version) {
    return new ChallengeOverlayVersionResponse(
        version.id(),
        version.familyId(),
        version.version(),
        version.name(),
        version.state(),
        version.revision(),
        version.rubricKind(),
        version.userPrompt(),
        version.customDimensions() == null
            ? null
            : version.customDimensions().stream().map(RubricCustomDimensionDto::from).toList(),
        version.baselineVersionId());
  }
}
