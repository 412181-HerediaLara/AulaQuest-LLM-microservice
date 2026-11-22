package ar.edu.utn.frc.tup.piv.llm.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Mediana por clave de las notas de varias repeticiones de un mismo caso. Es
 * genérica en la clave: sirve para dimensiones tipadas (estándar) y para claves
 * libres (rúbrica modular). */
public final class ScoreMedian {

  /** Divisor que distingue la cantidad par de la impar. */
  private static final int PAIR = 2;

  private ScoreMedian() { }

  /** Mediana por clave: valor central si hay cantidad impar; si es par, el
   * promedio de los dos centrales (HALF_UP). Solo claves presentes en todas.
   * @param repetitions notas de cada repetición válida, una por mapa
   * @param <K> tipo de la clave de dimensión
   * @return mediana de cada clave común, en el orden de la primera repetición
   * @throws IllegalArgumentException si la lista está vacía */
  public static <K> Map<K, Integer> of(List<Map<K, Integer>> repetitions) {
    Objects.requireNonNull(repetitions, "repetitions es obligatorio");
    if (repetitions.isEmpty()) {
      throw new IllegalArgumentException("Se necesita al menos una repetición para calcular la mediana");
    }
    Set<K> common = commonKeys(repetitions);
    Map<K, Integer> medians = new LinkedHashMap<>();
    for (K key : repetitions.get(0).keySet()) {
      if (common.contains(key)) {
        medians.put(key, medianOf(repetitions, key));
      }
    }
    return medians;
  }

  /** @param repetitions repeticiones con sus notas
   * @param <K> tipo de la clave
   * @return claves presentes en todas las repeticiones, en el orden de la
   *     primera */
  private static <K> Set<K> commonKeys(List<Map<K, Integer>> repetitions) {
    Set<K> common = new LinkedHashSet<>(repetitions.get(0).keySet());
    for (Map<K, Integer> repetition : repetitions.subList(1, repetitions.size())) {
      common.retainAll(repetition.keySet());
    }
    return common;
  }

  /** @param repetitions repeticiones con sus notas
   * @param key clave cuya mediana se calcula
   * @param <K> tipo de la clave
   * @return mediana de la clave entre todas las repeticiones */
  private static <K> int medianOf(List<Map<K, Integer>> repetitions, K key) {
    List<Integer> values = new ArrayList<>(repetitions.size());
    for (Map<K, Integer> repetition : repetitions) {
      values.add(repetition.get(key));
    }
    Collections.sort(values);
    int size = values.size();
    int middle = size / 2;
    if (size % PAIR != 0) {
      return values.get(middle);
    }
    long sum = Long.sum(values.get(middle - 1), values.get(middle));
    return BigDecimal.valueOf(sum)
        .divide(BigDecimal.valueOf(PAIR), 0, RoundingMode.HALF_UP)
        .intValueExact();
  }
}
