package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Regla de estabilidad de un caso de calibración: un caso es inestable si el
 * modelo no se pone de acuerdo consigo mismo entre repeticiones. */
public final class CaseStability {
  private CaseStability() { }

  /** Un caso es inestable si en alguna dimensión la diferencia entre la nota
   * máxima y la mínima de sus repeticiones válidas supera el umbral.
   * @param repetitions notas por dimensión de cada repetición válida; nulo si no hay guardadas
   * @param spread dispersión máxima tolerada, en puntos
   * @return true si alguna dimensión supera la dispersión; false sin repeticiones o con una sola */
  public static boolean isUnstable(List<Map<String, Integer>> repetitions, int spread) {
    if (repetitions == null || repetitions.size() < 2) {
      return false;
    }
    Map<String, int[]> bounds = new HashMap<>();
    for (Map<String, Integer> repetition : repetitions) {
      repetition.forEach((dimension, score) -> {
        int[] range = bounds.computeIfAbsent(dimension, key -> new int[] {Integer.MAX_VALUE, Integer.MIN_VALUE});
        range[0] = Math.min(range[0], score);
        range[1] = Math.max(range[1], score);
      });
    }
    return bounds.values().stream().anyMatch(range -> range[1] - range[0] > spread);
  }
}
