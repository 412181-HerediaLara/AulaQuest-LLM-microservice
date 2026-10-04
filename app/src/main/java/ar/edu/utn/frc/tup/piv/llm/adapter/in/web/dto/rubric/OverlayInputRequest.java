package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeRubricOverlayService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// Cuerpo de entrada de autosave de un overlay de rúbrica con nombres de cable snake_case.
public record OverlayInputRequest(
    String name,
    @JsonProperty("user_prompt") String userPrompt,
    @JsonProperty("custom_dimensions") List<RubricCustomDimensionDto> customDimensions) {

  /** @return el comando interno equivalente */
  public ChallengeRubricOverlayService.OverlayInput toCommand() {
    return new ChallengeRubricOverlayService.OverlayInput(
        name,
        userPrompt,
        customDimensions == null
            ? null
            : customDimensions.stream().map(RubricCustomDimensionDto::toCommand).toList());
  }
}
