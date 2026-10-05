package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import java.util.List;

// Cuerpo de entrada de un borrador de rúbrica con nombres de cable snake_case.
public record RubricInputRequest(
    String name,
    List<RubricDimensionDto> dimensions) {

  /** @return el comando interno equivalente */
  public RubricDraftService.RubricInput toCommand() {
    return new RubricDraftService.RubricInput(
        name,
        dimensions == null
            ? null
            : dimensions.stream().map(RubricDimensionDto::toCommand).toList());
  }
}
