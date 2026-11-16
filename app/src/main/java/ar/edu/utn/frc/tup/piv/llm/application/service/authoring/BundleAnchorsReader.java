package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;

/** Lee los tres niveles (bajo, medio y alto) de una dimensión de un bundle de
 * esquema 2: conducta, ejemplo y nota de referencia de cada uno. */
final class BundleAnchorsReader {
  /** Campos de los niveles de una dimensión. */
  static final Set<String> LEVEL_FIELDS = Set.of("low", "medium", "high");
  /** Campos de un nivel. */
  static final Set<String> ANCHOR_FIELDS = Set.of("behavior", "example", "reference_score");
  /** Largo máximo de la conducta y del ejemplo de un nivel. */
  static final int MAX_ANCHOR_TEXT = 1000;
  /** Nota de referencia por defecto del nivel bajo (plantilla institucional). */
  static final int DEFAULT_LOW_SCORE = 25;
  /** Nota de referencia por defecto del nivel medio (plantilla institucional). */
  static final int DEFAULT_MEDIUM_SCORE = 60;
  /** Nota de referencia por defecto del nivel alto (plantilla institucional). */
  static final int DEFAULT_HIGH_SCORE = 90;
  /** Aviso: el nivel no trae nota de referencia y se usa la por defecto. */
  static final String REFERENCE_SCORE_DEFAULTED = "REFERENCE_SCORE_DEFAULTED";

  private BundleAnchorsReader() {
  }

  /** Los tres niveles son obligatorios: publicar y calibrar los exigen.
   * @param issues acumulador de errores y avisos del bundle
   * @param node niveles de la dimensión, o null
   * @param path ruta de los niveles
   * @param key clave de la dimensión, o null si no se pudo leer
   * @return los tres niveles; null si falta alguno o no son válidos */
  static RubricAnchors levels(BundleIssues issues, JsonNode node, String path, String key) {
    String dimension = key == null ? "sin clave" : key;
    String missing = "La dimensión '" + dimension
        + "' necesita los tres niveles (bajo, medio y alto), cada uno con conducta y ejemplo";
    if (node == null || node.isNull()) {
      issues.error(path, BundleReader.REQUIRED, missing);
      return null;
    }
    JsonNode levels = issues.object(path, node, LEVEL_FIELDS);
    if (levels == null) {
      return null;
    }
    int before = issues.errorCount();
    RubricAnchor low = anchor(issues, levels.get("low"), path + "/low", "bajo de '" + dimension + "'",
        DEFAULT_LOW_SCORE, missing);
    RubricAnchor medium = anchor(issues, levels.get("medium"), path + "/medium", "medio de '" + dimension + "'",
        DEFAULT_MEDIUM_SCORE, missing);
    RubricAnchor high = anchor(issues, levels.get("high"), path + "/high", "alto de '" + dimension + "'",
        DEFAULT_HIGH_SCORE, missing);
    if (issues.errorCount() > before) {
      return null;
    }
    if (low.referenceScore() >= medium.referenceScore() || medium.referenceScore() >= high.referenceScore()) {
      issues.error(path, BundleLevelsReader.LEVELS_NOT_ORDERED,
          "Las notas de los niveles tienen que cumplir bajo < medio < alto");
      return null;
    }
    return new RubricAnchors(low, medium, high);
  }

  private static RubricAnchor anchor(BundleIssues issues, JsonNode node, String path, String level,
      int defaultScore, String missing) {
    if (node == null || node.isNull()) {
      issues.error(path, BundleReader.REQUIRED, missing);
      return null;
    }
    JsonNode item = issues.object(path, node, ANCHOR_FIELDS);
    if (item == null) {
      return null;
    }
    int before = issues.errorCount();
    String behavior = issues.requiredText(item.get("behavior"), path + "/behavior", MAX_ANCHOR_TEXT);
    String example = issues.requiredText(item.get("example"), path + "/example", MAX_ANCHOR_TEXT);
    int score = referenceScore(issues, item.get("reference_score"), path + "/reference_score", level, defaultScore);
    if (issues.errorCount() > before) {
      return null;
    }
    return new RubricAnchor(BundleReader.clean(behavior), score, BundleReader.clean(example));
  }

  /** @param issues acumulador de errores y avisos del bundle
   * @param node nota de referencia, o null
   * @param path ruta de la nota
   * @param level nombre del nivel, para los mensajes
   * @param defaultScore nota por defecto del nivel
   * @return la nota leída; sin ella, la por defecto de la plantilla, con aviso */
  private static int referenceScore(BundleIssues issues, JsonNode node, String path, String level,
      int defaultScore) {
    if (node == null || node.isNull()) {
      issues.warn(path, REFERENCE_SCORE_DEFAULTED, "Falta la nota de referencia del nivel " + level
          + ": se usa " + defaultScore + " (la plantilla institucional)");
      return defaultScore;
    }
    return issues.score(node, path, "La nota de referencia del nivel " + level);
  }
}
