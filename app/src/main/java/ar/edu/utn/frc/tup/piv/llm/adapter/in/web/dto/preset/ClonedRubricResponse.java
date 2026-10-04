package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

// DTO de frontera HTTP para EvaluationPresetService.ClonedRubric; componentes en snake_case.
public record ClonedRubricResponse(
    UUID id,
    @JsonProperty("family_id") UUID familyId,
    int version,
    String name,
    String state,
    long revision,
    @JsonProperty("rubric_kind") String rubricKind,
    @JsonProperty("user_prompt") String userPrompt,
    @JsonProperty("custom_dimensions") List<PresetDimensionResponse> customDimensions) {

  /**
   * @param rubric borrador de rúbrica creado por el clonado.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static ClonedRubricResponse from(EvaluationPresetService.ClonedRubric rubric) {
    List<RubricDraftService.DimensionCustomInput> dimensions = rubric.customDimensions();
    return new ClonedRubricResponse(
        rubric.id(),
        rubric.familyId(),
        rubric.version(),
        rubric.name(),
        rubric.state(),
        rubric.revision(),
        rubric.rubricKind(),
        rubric.userPrompt(),
        dimensions == null ? List.of() : dimensions.stream().map(PresetDimensionResponse::from).toList());
  }
}
