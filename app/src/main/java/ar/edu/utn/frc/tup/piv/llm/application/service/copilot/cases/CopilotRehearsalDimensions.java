package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotDraftAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** Las dimensiones del borrador con sus anclas, tal como las usa el ensayo. */
final class CopilotRehearsalDimensions {

  private CopilotRehearsalDimensions() {
  }

  /**
   * Las dimensiones del borrador como las ensaya la calibración, con sus tres
   * niveles como anclas y la nota de referencia del borrador (o la fija).
   * @param bundle borrador
   * @return una especificación por dimensión, en orden
   * @throws IllegalArgumentException si algún nivel no tiene conducta o si la
   *     dimensión no es válida
   */
  static List<RubricDimensionSpec> specsOf(JsonNode bundle) {
    List<RubricDimensionSpec> out = new ArrayList<>();
    for (JsonNode dimension : CopilotBundleView.dimensionsOf(bundle)) {
      JsonNode levels = dimension.path("levels");
      out.add(new RubricDimensionSpec(dimension.path("key").asText(), dimension.path("name").asText(),
          dimension.path("weight").decimalValue(), dimension.path("description").asText(),
          new RubricAnchors(anchorOf(levels, CopilotLevel.LOW), anchorOf(levels, CopilotLevel.MEDIUM),
              anchorOf(levels, CopilotLevel.HIGH))));
    }
    return out;
  }

  /**
   * @param bundle borrador
   * @return si cada dimensión trae sus tres niveles con conducta y ejemplo no
   *     vacíos
   */
  static boolean levelsComplete(JsonNode bundle) {
    for (JsonNode dimension : CopilotBundleView.dimensionsOf(bundle)) {
      JsonNode levels = dimension.path("levels");
      for (CopilotLevel level : CopilotLevel.values()) {
        JsonNode node = levels.path(level.jsonKey());
        if (!node.path("behavior").isTextual() || node.path("behavior").asText().isBlank()
            || !node.path("example").isTextual() || node.path("example").asText().isBlank()) {
          return false;
        }
      }
    }
    return true;
  }

  // Ancla de un nivel: conducta, ejemplo y nota de referencia del borrador (la
  // fija del código si el nivel no trae la suya).
  private static RubricAnchor anchorOf(JsonNode levels, CopilotLevel level) {
    JsonNode node = levels.path(level.jsonKey());
    return new RubricAnchor(node.path("behavior").asText(), CopilotDraftAnchors.scoreOf(node, level), node.path("example").asText());
  }
}
