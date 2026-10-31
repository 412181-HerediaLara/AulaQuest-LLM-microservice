package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;

/** Lee los niveles bajo, medio y alto de una dimensión del bundle. */
final class BundleLevelsReader {
  /** Campos de los niveles. */
  private static final Set<String> LEVELS_FIELDS = Set.of("low", "medium", "high");
  /** Campos de un nivel. */
  private static final Set<String> LEVEL_FIELDS = Set.of("behavior", "example", "reference_score");
  /** Largo máximo de la conducta y del ejemplo, el mismo de las anclas. */
  private static final int MAX_TEXT = 1000;
  /** Notas en orden. */
  static final String LEVELS_NOT_ORDERED = "LEVELS_NOT_ORDERED";

  private BundleLevelsReader() {
  }

  /** @param reader lector con los errores
   * @param node niveles de la dimensión
   * @param path ruta de los niveles
   * @return las anclas, o {@code null} si alguna no cumple */
  static RubricAnchors read(BundleReader reader, JsonNode node, String path) {
    JsonNode levels = reader.object(node, path, LEVELS_FIELDS);
    if (levels == null) {
      return null;
    }
    RubricAnchor low = level(reader, levels.get("low"), path + ".low");
    RubricAnchor medium = level(reader, levels.get("medium"), path + ".medium");
    RubricAnchor high = level(reader, levels.get("high"), path + ".high");
    if (low == null || medium == null || high == null) {
      return null;
    }
    if (low.referenceScore() >= medium.referenceScore() || medium.referenceScore() >= high.referenceScore()) {
      reader.add(path, LEVELS_NOT_ORDERED, "Las notas tienen que cumplir bajo < medio < alto");
      return null;
    }
    return new RubricAnchors(low, medium, high);
  }

  private static RubricAnchor level(BundleReader reader, JsonNode node, String path) {
    JsonNode level = reader.object(node, path, LEVEL_FIELDS);
    if (level == null) {
      return null;
    }
    String behavior = reader.requiredText(level.get("behavior"), path + ".behavior", MAX_TEXT);
    String example = reader.requiredText(level.get("example"), path + ".example", MAX_TEXT);
    int score = reader.score(level.get("reference_score"), path + ".reference_score");
    if (behavior == null || example == null || score < 0) {
      return null;
    }
    return new RubricAnchor(BundleReader.clean(behavior), score, BundleReader.clean(example));
  }
}
