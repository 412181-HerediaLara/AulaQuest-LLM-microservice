package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** Arma los vectores objetivo de los casos de prueba: un puntaje de 0 a 100 por
 * dimensión de la rúbrica. Los casos son mixtos: cada dimensión recorre los
 * niveles bajo, medio y alto en distintos casos, y no hay dos vectores iguales.
 * Es pura y determinista: la misma semilla da los mismos vectores. */
public final class TargetScorePlan {
  /** Bandas de puntaje, de bajo a alto: {mínimo, máximo} inclusive. */
  private static final int[][] BANDS = {{15, 35}, {45, 65}, {75, 95}};
  /** Valores posibles dentro de cada banda. */
  private static final int BAND_SIZE = 21;
  /** Intentos para hallar un vector no repetido antes de rendirse. */
  private static final int ATTEMPTS = 1000;
  /** Promedio hasta el cual el caso cuenta como bajo. */
  private static final int LOW_MEAN = 40;
  /** Promedio desde el cual el caso cuenta como alto. */
  private static final int HIGH_MEAN = 70;

  private TargetScorePlan() {
  }

  /** @param keys claves de la rúbrica, en orden; no vacías, sin repetir
   * @param count cantidad de casos, al menos 1
   * @param seed semilla; la misma da los mismos vectores
   * @return {@code count} vectores con una nota de 0 a 100 por clave
   * @throws IllegalArgumentException si las claves o la cantidad no sirven,
   *     o si no hay tantos vectores distintos */
  public static List<Map<String, Integer>> plan(List<String> keys, int count, long seed) {
    requireKeys(keys);
    if (count <= 0) {
      throw new IllegalArgumentException("count must be at least 1");
    }
    requireCapacity(keys.size(), count);
    Random random = new Random(seed);
    List<List<Integer>> bandsByKey = new ArrayList<>(keys.size());
    keys.forEach(unused -> bandsByKey.add(balancedBands(count, random)));
    Set<List<Integer>> seen = new HashSet<>();
    List<Map<String, Integer>> plan = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      List<Integer> vector = distinctVector(bandsByKey, index, random, seen);
      plan.add(scoresOf(keys, vector));
    }
    return List.copyOf(plan);
  }

  private static Map<String, Integer> scoresOf(List<String> keys, List<Integer> vector) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    for (int key = 0; key < keys.size(); key++) {
      scores.put(keys.get(key), vector.get(key));
    }
    return Collections.unmodifiableMap(scores);
  }

  /** @param scores puntajes de un vector objetivo
   * @return LOW, MEDIUM o HIGH según el promedio: pista para la UI, no
   *     reemplaza al vector */
  public static String levelOf(Map<String, Integer> scores) {
    if (scores.isEmpty()) {
      throw new IllegalArgumentException("scores must not be empty");
    }
    double mean = scores.values().stream().mapToInt(Integer::intValue).average().orElseThrow();
    if (mean <= LOW_MEAN) {
      return "LOW";
    }
    return mean >= HIGH_MEAN ? "HIGH" : "MEDIUM";
  }

  // Cada dimensión reparte sus bandas en partes iguales entre los casos
  // y en orden aleatorio.
  private static List<Integer> balancedBands(int count, Random random) {
    List<Integer> bands = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      bands.add(index % BANDS.length);
    }
    Collections.shuffle(bands, random);
    return bands;
  }

  // Elige un valor dentro de la banda de cada dimensión y repite si el
  // vector ya salió.
  private static List<Integer> distinctVector(List<List<Integer>> bandsByKey, int index, Random random,
      Set<List<Integer>> seen) {
    for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
      List<Integer> vector = candidateVector(bandsByKey, index, random);
      if (seen.add(vector)) {
        return vector;
      }
    }
    throw new IllegalStateException("No se pudo armar un vector objetivo distinto");
  }

  private static List<Integer> candidateVector(List<List<Integer>> bandsByKey, int index, Random random) {
    List<Integer> vector = new ArrayList<>(bandsByKey.size());
    for (List<Integer> bands : bandsByKey) {
      int[] band = BANDS[bands.get(index)];
      vector.add(band[0] + random.nextInt(BAND_SIZE));
    }
    return vector;
  }

  private static void requireKeys(List<String> keys) {
    if (keys == null || keys.isEmpty()) {
      throw new IllegalArgumentException("keys must not be empty");
    }
    if (keys.stream().anyMatch(key -> key == null || key.isBlank())) {
      throw new IllegalArgumentException("keys must not be blank");
    }
    if (new HashSet<>(keys).size() != keys.size()) {
      throw new IllegalArgumentException("keys must not repeat");
    }
  }

  // Cada dimensión tiene BAND_SIZE * bandas valores; con eso se cuentan
  // los vectores posibles.
  private static void requireCapacity(int keyCount, int count) {
    BigInteger distinct = BigInteger.valueOf((long) BAND_SIZE * BANDS.length).pow(keyCount);
    if (BigInteger.valueOf(count).compareTo(distinct) > 0) {
      throw new IllegalArgumentException("count " + count + " exceeds the distinct target vectors");
    }
  }
}
