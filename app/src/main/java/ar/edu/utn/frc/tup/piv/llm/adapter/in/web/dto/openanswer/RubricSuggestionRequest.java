package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.RubricSuggestionService;
import com.fasterxml.jackson.annotation.JsonProperty;

// Pedido de sugerencia de rúbrica en snake_case (L5). Nunca trae
// respuestas de alumnos: solo los textos del docente.
/** @param questionStatement enunciado de la pregunta
 * @param gradingInstructions rúbrica que ya escribió el docente, opcional
 * @param referenceAnswer respuesta modelo, opcional */
public record RubricSuggestionRequest(
    @JsonProperty("question_statement") String questionStatement,
    @JsonProperty("grading_instructions") String gradingInstructions,
    @JsonProperty("reference_answer") String referenceAnswer) {

  /** @return el comando del caso de uso */
  public RubricSuggestionService.Command toCommand() {
    return new RubricSuggestionService.Command(questionStatement, gradingInstructions, referenceAnswer);
  }
}
