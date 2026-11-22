package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;

/** Puntajes de referencia de las anclas de una dimensión, con los que la
 * calibración por nivel convierte una nota en nivel. */
final class AnchorScores {
  private AnchorScores() { }

  /** @param json lector de JSON
   * @param anchors anclas en JSON ({@code low/medium/high} con
   *     {@code referenceScore})
   * @return los puntajes en orden ascendente; vacío si no tiene */
  static List<Integer> of(ObjectMapper json, String anchors) {
    try {
      JsonNode node = json.readTree(anchors);
      List<Integer> scores = new ArrayList<>();
      if (node != null) {
        node.fields().forEachRemaining(level -> {
          JsonNode value = level.getValue();
          JsonNode score = value.isObject() ? value.get("referenceScore") : value;
          if (score != null && score.isInt()) {
            scores.add(score.intValue());
          }
        });
      }
      return scores.stream().sorted().toList();
    } catch (JsonProcessingException failure) {
      return List.of();
    }
  }
}
