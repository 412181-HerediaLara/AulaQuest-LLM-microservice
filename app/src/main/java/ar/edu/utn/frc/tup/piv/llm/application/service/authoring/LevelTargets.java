package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Modo LEVELS del generador de casos: lleva cada puntaje pedido a la nota del
// ancla de su nivel (25, 60 o 90) y arma lo que ve el generador: el nivel pedido
// por clave y la conducta y el ejemplo de ESE nivel de la rúbrica.
/** Objetivo por nivel de la plantilla v6. */
final class LevelTargets {
  private LevelTargets() {
  }

  // En el orden de las claves de la rúbrica; las que no estén en ella van al final.
  /** @param requested puntaje pedido por clave
   * @param keys claves de la rúbrica, en orden
   * @param dimensions rúbrica con las anclas de cada dimensión
   * @return la nota del ancla más cercana a cada puntaje, entre las anclas de
   *     SU dimensión (las de referencia por defecto si la clave no está en la
   *     rúbrica) */
  static Map<String, Integer> anchorsOf(Map<String, Integer> requested, List<String> keys,
      List<RubricDimensionSpec> dimensions) {
    Map<String, Integer> anchors = new LinkedHashMap<>();
    for (String key : keys) {
      if (requested.containsKey(key)) {
        anchors.put(key, TargetScorePlan.anchorScoreOf(requested.get(key), scoresOf(key, dimensions)));
      }
    }
    requested.forEach((key, score) -> anchors.putIfAbsent(key,
        TargetScorePlan.anchorScoreOf(score, scoresOf(key, dimensions))));
    return anchors;
  }

  // Las notas de referencia (bajo, medio, alto) de las anclas de la dimensión.
  private static List<Integer> scoresOf(String key, List<RubricDimensionSpec> dimensions) {
    return dimensions.stream().filter(dimension -> dimension.key().equals(key)).findFirst()
        .map(dimension -> dimension.anchors().scores())
        .orElse(TargetScorePlan.DEFAULT_ANCHORS);
  }

  /** @param json serializador JSON
   * @param data bloque de datos del usuario
   * @param target nota del ancla por clave
   * @param dimensions rúbrica con sus anclas
   * @return los datos más el nivel pedido y su conducta; sin números sueltos */
  static String text(AuthoringJson json, String data, Map<String, Integer> target,
      List<RubricDimensionSpec> dimensions) {
    Map<String, RubricDimensionSpec> byKey = new LinkedHashMap<>();
    dimensions.forEach(dimension -> byKey.put(dimension.key(), dimension));
    Map<String, String> levels = new LinkedHashMap<>();
    List<Map<String, String>> behaviors = new ArrayList<>();
    target.forEach((key, score) -> {
      String level = TargetScorePlan.levelOfScore(score, scoresOf(key, dimensions));
      levels.put(key, level);
      behaviors.add(behaviorOf(key, level, byKey));
    });
    return data + AuthoringPrompts.delimit("nivel_pedido", json.write(behaviors))
        + "NIVELES: " + json.write(levels) + "\n";
  }

  private static Map<String, String> behaviorOf(String key, String level,
      Map<String, RubricDimensionSpec> byKey) {
    RubricDimensionSpec dimension = byKey.get(key);
    if (dimension == null) {
      throw new IllegalArgumentException("La rúbrica no tiene la clave " + key);
    }
    RubricAnchor anchor = anchorOf(dimension.anchors(), level);
    Map<String, String> behavior = new LinkedHashMap<>();
    behavior.put("clave", key);
    behavior.put("nivel", level);
    behavior.put("conducta", anchor.behavior());
    if (anchor.example() != null && !anchor.example().isBlank()) {
      behavior.put("ejemplo", anchor.example());
    }
    return behavior;
  }

  private static RubricAnchor anchorOf(RubricAnchors anchors, String level) {
    return switch (level) {
      case "LOW" -> anchors.low();
      case "MEDIUM" -> anchors.medium();
      default -> anchors.high();
    };
  }
}
