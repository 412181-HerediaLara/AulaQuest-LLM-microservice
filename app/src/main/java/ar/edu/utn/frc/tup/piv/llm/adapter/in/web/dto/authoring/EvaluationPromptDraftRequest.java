package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftInput;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Pedido de prompt detallado del evaluador del tutor.
 * @param teacherPrompt qué evaluar y cómo, en palabras del docente
 * @param dimensions rúbrica 1..N con pesos que suman 100 */
public record EvaluationPromptDraftRequest(
    @JsonProperty("teacher_prompt") String teacherPrompt, List<RubricDimensionRequest> dimensions) {

  /** @return la entrada validada por el dominio */
  public PromptDraftInput toDomain() {
    if (dimensions == null) {
      throw new IllegalArgumentException("dimensions are required");
    }
    return new PromptDraftInput(teacherPrompt, dimensions.stream().map(d -> {
      if (d == null) {
        throw new IllegalArgumentException("dimensions cannot contain null items");
      }
      return d.toDomain();
    }).toList());
  }
}
