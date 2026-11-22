package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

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
  /** Notas de referencia por defecto de las anclas, de bajo a alto: las que rigen
   * cuando la dimensión no trae las suyas. */
  public static final List<Integer> DEFAULT_ANCHORS = List.of(25, 60, 90);
  /** Cantidad de anclas de una dimensión. */
  private static final int ANCHOR_COUNT = 3;
  /** Nombres de los niveles, de bajo a alto. */
  private static final List<String> LEVEL_NAMES = List.of("LOW", "MEDIUM", "HIGH");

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

  // Como plan, pero cada dimensión recibe un nivel (bajo, medio o alto) y el
  // objetivo es la nota del ancla: 25, 60 o 90. Cada dimensión reparte los
  // niveles en partes iguales y en orden aleatorio entre los casos. Los vectores
  // son distintos mientras haya vectores posibles (3 a la cantidad de claves).
  /** @param keys claves de la rúbrica, en orden; no vacías, sin repetir
   * @param count cantidad de casos, al menos 1
   * @param seed semilla; la misma da los mismos vectores
   * @return {@code count} vectores con 25, 60 o 90 por clave */
  public static List<Map<String, Integer>> planLevels(List<String> keys, int count, long seed) {
    return planLevels(keys, count, seed, Map.of());
  }

  // El objetivo de un nivel es la nota del ancla del docente, no 25, 60 o 90.
  /** @param keys claves de la rúbrica, en orden; no vacías, sin repetir
   * @param count cantidad de casos, al menos 1
   * @param seed semilla; la misma da los mismos vectores
   * @param anchorsByKey notas de las anclas por clave; sin clave, las por defecto
   * @return {@code count} vectores con la nota del ancla de un nivel por clave
   * @throws IllegalArgumentException si las anclas de una clave no son tres */
  public static List<Map<String, Integer>> planLevels(List<String> keys, int count, long seed,
      Map<String, List<Integer>> anchorsByKey) {
    requireKeys(keys);
    if (count <= 0) {
      throw new IllegalArgumentException("count must be at least 1");
    }
    List<List<Integer>> anchors = keys.stream().map(key -> anchorsFor(anchorsByKey, key)).toList();
    boolean distinct = BigInteger.valueOf(ANCHOR_COUNT).pow(keys.size())
        .compareTo(BigInteger.valueOf(count)) >= 0;
    Random random = new Random(seed);
    for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
      List<List<Integer>> vectors = levelVectors(anchors, count, random);
      if (!distinct || allDistinct(vectors)) {
        return vectors.stream().map(vector -> scoresOf(keys, vector)).toList();
      }
    }
    throw new IllegalStateException("No se pudo armar un vector objetivo distinto");
  }

  private static List<List<Integer>> levelVectors(List<List<Integer>> anchors, int count, Random random) {
    List<List<Integer>> bandsByKey = anchors.stream().map(unused -> balancedBands(count, random)).toList();
    return IntStream.range(0, count).mapToObj(index -> levelVector(bandsByKey, anchors, index)).toList();
  }

  private static List<Integer> levelVector(List<List<Integer>> bandsByKey, List<List<Integer>> anchors,
      int index) {
    return IntStream.range(0, bandsByKey.size())
        .mapToObj(key -> anchors.get(key).get(bandsByKey.get(key).get(index))).toList();
  }

  private static List<Integer> anchorsFor(Map<String, List<Integer>> anchorsByKey, String key) {
    List<Integer> anchors = anchorsByKey == null ? null : anchorsByKey.get(key);
    return anchors == null ? DEFAULT_ANCHORS : requireAnchors(anchors);
  }

  private static List<Integer> requireAnchors(List<Integer> anchors) {
    if (anchors.size() != ANCHOR_COUNT || anchors.stream().anyMatch(Objects::isNull)) {
      throw new IllegalArgumentException("anchors must be low, medium and high");
    }
    return anchors;
  }

  private static boolean allDistinct(List<List<Integer>> vectors) {
    return new HashSet<>(vectors).size() == vectors.size();
  }

  // Un solo criterio de nivel en toda la plataforma: el ancla más cercana de la
  // dimensión, y en un empate el nivel más bajo (CalibrationLevels).
  /** @param score puntaje de 0 a 100
   * @param anchors notas de las anclas de la dimensión: bajo, medio y alto
   * @return su nivel: LOW, MEDIUM o HIGH, el del ancla más cercana (en empate,
   *     el más bajo)
   * @throws IllegalArgumentException si las anclas no son tres */
  public static String levelOfScore(int score, List<Integer> anchors) {
    return LEVEL_NAMES.get(CalibrationLevels.levelOf(score, requireAnchors(anchors)));
  }

  /** @param score puntaje de 0 a 100
   * @param anchors notas de las anclas de la dimensión: bajo, medio y alto
   * @return la nota del ancla más cercana a ese puntaje
   * @throws IllegalArgumentException si las anclas no son tres */
  public static int anchorScoreOf(int score, List<Integer> anchors) {
    return anchors.get(CalibrationLevels.levelOf(score, requireAnchors(anchors)));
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
