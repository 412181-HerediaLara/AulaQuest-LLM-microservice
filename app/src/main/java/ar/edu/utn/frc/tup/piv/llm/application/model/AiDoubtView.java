package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** @param state estado; AUTO_RELEASED es la nota liberada sin revisar
 * @param repetitions nota de cada repetición, por dimensión y final
 * @param disagreeingDimensions dimensiones en que no coinciden
 * @param reviewDueAt cuándo se libera la nota de la IA si nadie la revisa
 * @param team veredicto a, b y arbiter por dimensión, o {@code null} si
 *     la evaluación no la hizo el equipo */
public record AiDoubtView(
    EvaluationDoubtState state,
    List<Repetition> repetitions,
    List<String> disagreeingDimensions,
    Instant reviewDueAt,
    JsonNode team) {

  /** Copia las listas para que la vista sea inmutable. */
  public AiDoubtView {
    repetitions = List.copyOf(repetitions);
    disagreeingDimensions = List.copyOf(disagreeingDimensions);
  }

  /** @param doubt duda persistida
   * @param team veredicto del equipo, o {@code null}
   * @return la vista de esa duda */
  public static AiDoubtView of(EvaluationDoubt doubt, JsonNode team) {
    return new AiDoubtView(
        doubt.state(),
        doubt.repetitions().stream()
            .map(r -> new Repetition(r.finalScore(), r.dimensions()))
            .toList(),
        doubt.disagreeingDimensions(),
        doubt.releaseDueAt(),
        team);
  }

  /** @param score nota final de la repetición
   * @param dimensions nota de cada dimensión por clave */
  public record Repetition(int score, Map<String, Integer> dimensions) {
    /** Copia el mapa para que la vista sea inmutable. */
    public Repetition {
      dimensions = Map.copyOf(dimensions);
    }
  }
}
