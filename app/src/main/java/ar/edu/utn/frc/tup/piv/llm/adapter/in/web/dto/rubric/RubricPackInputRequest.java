package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import java.util.List;

/**
 * Cuerpo HTTP de creación o actualización de un pack modular de curso.
 * @param name nombre del pack
 * @param dimensions dimensiones libres del pack
 */
public record RubricPackInputRequest(String name, List<RubricCustomDimensionDto> dimensions) {
  /**
   * Convierte el cuerpo HTTP al comando de aplicación.
   * @return comando de pack
   */
  public CourseRubricPackService.PackInput toCommand() {
    List<DimensionCustomInput> commandDimensions = dimensions == null ? null
        : dimensions.stream().map(RubricCustomDimensionDto::toCommand).toList();
    return new CourseRubricPackService.PackInput(name, commandDimensions);
  }
}
