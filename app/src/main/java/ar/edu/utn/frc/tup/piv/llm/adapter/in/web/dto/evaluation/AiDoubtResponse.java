package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDoubtView;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;

// Duda de la IA sobre una nota, en snake_case. Solo la ve el docente.
// Las claves de dimensión (repetitions y team) se devuelven tal cual.
public record AiDoubtResponse(
    String state,
    List<Repetition> repetitions,
    @JsonProperty("disagreeing_dimensions") List<String> disagreeingDimensions,
    @JsonProperty("review_due_at") Instant reviewDueAt,
    JsonNode team) {

  /** @param view duda de la IA, o {@code null} si el intento no dudó
   * @return su DTO de frontera, o {@code null} para que el campo se omita */
  public static AiDoubtResponse from(AiDoubtView view) {
    if (view == null) {
      return null;
    }
    return new AiDoubtResponse(
        view.state().name(),
        view.repetitions().stream().map(r -> new Repetition(r.score(), r.dimensions())).toList(),
        view.disagreeingDimensions(),
        view.reviewDueAt(),
        view.team());
  }

  // Nota de una repetición del evaluador: la final y la de cada dimensión.
  public record Repetition(int score, Map<String, Integer> dimensions) { }
}
