package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Cobertura de niveles de un golden set (D5).
 * Con más de {@value #FREE_CASES} casos hace falta al menos uno por nivel de
 * ancla (bajo, medio y alto). El nivel de un caso sale de su nota de
 * referencia: el promedio de sus dimensiones, contra el promedio de las
 * anclas de la rúbrica. Con hasta {@value #FREE_CASES} casos no se exige
 * nada, como antes. */
public final class GoldenSetLevelCoverage {
  /** Código de la violación cuando falta un nivel. */
  public static final String CODE = "LEVELS_MISSING";
  /** Casos que se admiten sin exigir cobertura. */
  public static final int FREE_CASES = 5;
  /** Nombres de los niveles, del más bajo al más alto. */
  private static final List<String> NAMES = List.of("LOW", "MEDIUM", "HIGH");

  private GoldenSetLevelCoverage() { }

  /** @param caseScores nota de referencia por dimensión de cada caso
   * @param anchors puntajes de ancla de cada dimensión (bajo, medio, alto)
   * @return los niveles sin ningún caso, del más bajo al más alto; vacío si no
   *     se exige cobertura o si la rúbrica no trae las tres anclas */
  public static List<String> missing(List<Map<String, Integer>> caseScores, List<List<Integer>> anchors) {
    if (caseScores.size() <= FREE_CASES || anchors.isEmpty()
        || anchors.stream().anyMatch(scale -> scale.size() != NAMES.size())) {
      return List.of();
    }
    List<Integer> scale = new ArrayList<>();
    for (int level = 0; level < NAMES.size(); level++) {
      scale.add(mean(anchors, level));
    }
    scale.sort(Integer::compare);
    boolean[] covered = new boolean[NAMES.size()];
    for (Map<String, Integer> scores : caseScores) {
      int average = (int) Math.round(scores.values().stream().mapToInt(Integer::intValue).average().orElse(0));
      covered[CalibrationLevels.levelOf(average, scale)] = true;
    }
    List<String> missing = new ArrayList<>();
    for (int level = 0; level < covered.length; level++) {
      if (!covered[level]) {
        missing.add(NAMES.get(level));
      }
    }
    return missing;
  }

  /** @param scores nota de referencia por dimensión de un caso
   * @param anchors puntajes de ancla de cada dimensión (bajo, medio y alto)
   * @return el nivel del caso (0 bajo, 1 medio, 2 alto), o -1 si la rúbrica
   *     no trae las tres anclas y no hay escala para ubicarlo */
  public static int levelOf(Map<String, Integer> scores, List<List<Integer>> anchors) {
    if (anchors.isEmpty() || anchors.stream().anyMatch(scale -> scale.size() != NAMES.size())) {
      return -1;
    }
    List<Integer> scale = new ArrayList<>();
    for (int level = 0; level < NAMES.size(); level++) {
      scale.add(mean(anchors, level));
    }
    scale.sort(Integer::compare);
    int average = (int) Math.round(scores.values().stream().mapToInt(Integer::intValue).average().orElse(0));
    return CalibrationLevels.levelOf(average, scale);
  }

  private static int mean(List<List<Integer>> anchors, int level) {
    return (int) Math.round(anchors.stream()
        .mapToInt(scale -> scale.stream().sorted().toList().get(level)).average().orElse(0));
  }

  /** @param missing niveles sin caso
   * @return el mensaje para el docente */
  public static String message(List<String> missing) {
    return "Con más de " + FREE_CASES + " casos hace falta al menos uno por nivel de ancla; faltan casos de nivel "
        + String.join(", ", missing) + " según la nota de referencia";
  }
}
