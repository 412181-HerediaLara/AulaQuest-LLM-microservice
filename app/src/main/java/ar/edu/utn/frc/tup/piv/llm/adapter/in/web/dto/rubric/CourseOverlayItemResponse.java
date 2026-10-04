package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeRubricOverlayService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

// Ítem de overlay de rúbrica por desafío con nombres de cable snake_case.
public record CourseOverlayItemResponse(
    @JsonProperty("challenge_id") UUID challengeId,
    UUID id,
    @JsonProperty("family_id") UUID familyId,
    int version,
    String name,
    String state,
    long revision,
    @JsonProperty("rubric_kind") String rubricKind,
    @JsonProperty("baseline_version_id") UUID baselineVersionId) {

  /** @param item ítem interno a exponer
   * @return el DTO de frontera */
  public static CourseOverlayItemResponse from(
      ChallengeRubricOverlayService.CourseOverlayItem item) {
    return new CourseOverlayItemResponse(
        item.challengeId(),
        item.id(),
        item.familyId(),
        item.version(),
        item.name(),
        item.state(),
        item.revision(),
        item.rubricKind(),
        item.baselineVersionId());
  }
}
