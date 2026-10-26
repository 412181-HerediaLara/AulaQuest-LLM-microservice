package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricSuggestion;
import com.fasterxml.jackson.annotation.JsonProperty;

// Rúbrica sugerida en snake_case (L5), solo para el docente. Se copia a
// grading_instructions; no se guarda en ningún lado.
/** @param gradingInstructions rúbrica sugerida
 * @param rationale qué propone y por qué
 * @param model modelo que la produjo
 * @param promptVersion versión del prompt del asistente */
public record RubricSuggestionResponse(
    @JsonProperty("grading_instructions") String gradingInstructions,
    @JsonProperty("rationale") String rationale,
    @JsonProperty("model") String model,
    @JsonProperty("prompt_version") String promptVersion) {

  /** @param suggestion sugerencia del dominio
   * @return la respuesta HTTP */
  public static RubricSuggestionResponse from(RubricSuggestion suggestion) {
    return new RubricSuggestionResponse(suggestion.gradingInstructions(), suggestion.rationale(),
        suggestion.model(), suggestion.promptVersion());
  }
}
