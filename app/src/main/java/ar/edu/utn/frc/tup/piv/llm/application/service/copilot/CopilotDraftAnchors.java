package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Las notas de referencia de las anclas de cada dimensión del borrador: las del
 * docente cuando el nivel trae su {@code reference_score} (la rúbrica heredada
 * del curso) y, si no la trae, la fija del código para ese nivel. */
public final class CopilotDraftAnchors {
  /** Nota máxima de una referencia. */
  private static final int MAX_SCORE = 100;

  private CopilotDraftAnchors() {
  }

  /** @param level nodo del nivel dentro de la dimensión, o ausente
   * @param which nivel que se lee
   * @return la nota de referencia del nivel: la del borrador si es un entero de
   *     0 a 100, y si no la fija del código */
  public static int scoreOf(JsonNode level, CopilotLevel which) {
    JsonNode score = level == null ? null : level.get("reference_score");
    boolean valid = score != null && score.isIntegralNumber() && score.intValue() >= 0 && score.intValue() <= MAX_SCORE;
    return valid ? score.intValue() : which.referenceScore();
  }

  /** @param bundle borrador, o nulo
   * @return por clave de dimensión, las notas de sus anclas: bajo, medio y alto */
  public static Map<String, List<Integer>> of(JsonNode bundle) {
    Map<String, List<Integer>> anchors = new LinkedHashMap<>();
    JsonNode dimensions = bundle == null ? null : bundle.get("dimensions");
    if (dimensions == null || !dimensions.isArray()) {
      return anchors;
    }
    for (JsonNode dimension : dimensions) {
      String key = dimension.path("key").asText(null);
      if (key != null && !key.isBlank()) {
        JsonNode levels = dimension.path("levels");
        anchors.put(key, List.of(scoreOf(levels.get("low"), CopilotLevel.LOW),
            scoreOf(levels.get("medium"), CopilotLevel.MEDIUM), scoreOf(levels.get("high"), CopilotLevel.HIGH)));
      }
    }
    return anchors;
  }
}
