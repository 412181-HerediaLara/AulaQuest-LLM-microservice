package ar.edu.utn.frc.tup.piv.llm.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Calcula el MAE y el error máximo entre scores humanos y del modelo, y decide
 * con el veredicto D si la corrida aprueba. */
public final class CalibrationMetrics {
  /** Divisor para convertir un peso porcentual (0-100) en factor (0-1). */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** Escala decimal con la que se redondean el MAE final y el desvío por caso.
   */
  private static final int MAE_SCALE = 4;
  /** Score/peso máximo válido para una dimensión. */
  private static final int MAX_SCORE = 100;

  private CalibrationMetrics() { }

  /** Veredicto D: aprueba solo si se cumplen las tres condiciones a la vez.
   * @param cases casos con score humano y del modelo
   * @param weights peso de cada dimensión fija, deben sumar 100
   * @param limits umbrales con los que se decide si aprueba
   * @return MAE final ponderado, error individual máximo, mayor desvío de la
   *     nota final de un caso y si aprueba
   * @throws IllegalArgumentException si no hay casos */
  public static Result assess(List<CaseScores> cases,
      Map<Dimension, Integer> weights, Thresholds limits) {
    if (cases == null || cases.isEmpty()) {
      throw new IllegalArgumentException("A calibration needs at least one case");
    }
    validateWeights(weights);
    BigDecimal accumulatedFinalError = BigDecimal.ZERO;
    BigDecimal maxCaseFinalError = BigDecimal.ZERO;
    int maxIndividualError = 0;

    for (CaseScores scores : cases) {
      BigDecimal humanFinal = BigDecimal.ZERO;
      BigDecimal modelFinal = BigDecimal.ZERO;
      for (Dimension dimension : Dimension.values()) {
        int human = scores.humanScores().get(dimension);
        int model = scores.modelScores().get(dimension);
        int error = Math.abs(model - human);
        maxIndividualError = Math.max(maxIndividualError, error);
        BigDecimal factor = BigDecimal.valueOf(weights.get(dimension)).divide(ONE_HUNDRED);
        humanFinal = humanFinal.add(BigDecimal.valueOf(human).multiply(factor));
        modelFinal = modelFinal.add(BigDecimal.valueOf(model).multiply(factor));
      }
      BigDecimal caseFinalError = humanFinal.subtract(modelFinal).abs();
      accumulatedFinalError = accumulatedFinalError.add(caseFinalError);
      maxCaseFinalError = maxCaseFinalError.max(caseFinalError);
    }
    return verdict(accumulatedFinalError, cases.size(), maxIndividualError, maxCaseFinalError, limits);
  }

  private static void validateWeights(Map<Dimension, Integer> weights) {
    if (weights == null || weights.size() != Dimension.values().length) {
      throw new IllegalArgumentException("Weights must define the five dimensions");
    }
    int total = 0;
    for (Dimension dimension : Dimension.values()) {
      Integer weight = weights.get(dimension);
      if (weight == null || weight < 0 || weight > MAX_SCORE) {
        throw new IllegalArgumentException("Invalid weight for " + dimension);
      }
      total += weight;
    }
    if (total != MAX_SCORE) {
      throw new IllegalArgumentException("Weights must total 100");
    }
  }

  /** Las cinco dimensiones fijas de la rúbrica de evaluación. */
  public enum Dimension {
    /** Independencia del alumno al resolver, sin necesitar que se le dé la
     * respuesta. */
    AUTONOMY,
    /** Claridad de la explicación del tutor. */
    CLARITY,
    /** Progresión pedagógica de la interacción. */
    PROGRESSION,
    /** Cumplimiento de las reglas de la consigna/desafío. */
    COMPLIANCE,
    /** Eficiencia de la interacción (largo, cantidad de turnos). */
    EFFICIENCY
  }

  /** Scores de un caso, humanos y del modelo, por dimensión fija.
   * @param humanScores scores del docente
   * @param modelScores scores del modelo */
  public record CaseScores(
      Map<Dimension, Integer> humanScores, Map<Dimension, Integer> modelScores) {
    /** Valida y copia los scores humano y del modelo, exigiendo las cinco
     * dimensiones. */
    public CaseScores {
      humanScores = immutableScores(humanScores, "human");
      modelScores = immutableScores(modelScores, "model");
    }

    private static Map<Dimension, Integer> immutableScores(
        Map<Dimension, Integer> scores, String label) {
      if (scores == null || scores.size() != Dimension.values().length) {
        throw new IllegalArgumentException(label + " scores must define the five dimensions");
      }
      Map<Dimension, Integer> copy = new EnumMap<>(Dimension.class);
      for (Dimension dimension : Dimension.values()) {
        Integer score = scores.get(dimension);
        if (score == null || score < 0 || score > MAX_SCORE) {
          throw new IllegalArgumentException("Invalid " + label + " score for " + dimension);
        }
        copy.put(dimension, score);
      }
      return Map.copyOf(copy);
    }
  }

  /** Veredicto D con dimensiones libres: mismas tres condiciones que {@link
   * #assess}.
   * @param humanScoresList scores humanos por caso, por clave de dimensión
   * @param modelScoresList scores del modelo por caso, por dimensión
   * @param weights peso de cada dimensión, por clave
   * @param limits umbrales con los que se decide si aprueba
   * @return MAE final ponderado, error individual máximo, mayor desvío de la
   *     nota final de un caso y si aprueba
   * @throws IllegalArgumentException si no hay casos */
  public static Result assessDynamic(
      List<Map<String, Integer>> humanScoresList,
      List<Map<String, Integer>> modelScoresList,
      Map<String, BigDecimal> weights,
      Thresholds limits) {
    if (modelScoresList == null || modelScoresList.isEmpty()) {
      throw new IllegalArgumentException("A calibration needs at least one case");
    }
    BigDecimal accumulatedFinalError = BigDecimal.ZERO;
    BigDecimal maxCaseFinalError = BigDecimal.ZERO;
    int maxIndividualError = 0;
    int size = modelScoresList.size();

    for (int i = 0; i < size; i++) {
      Map<String, Integer> human =
          humanScoresList != null && i < humanScoresList.size() ? humanScoresList.get(i) : Map.of();
      Map<String, Integer> model = modelScoresList.get(i);
      BigDecimal humanFinal = BigDecimal.ZERO;
      BigDecimal modelFinal = BigDecimal.ZERO;
      if (weights != null) {
        for (var entry : weights.entrySet()) {
          String dim = entry.getKey();
          int h = human.getOrDefault(dim, 0);
          int m = model.getOrDefault(dim, 0);
          int error = Math.abs(m - h);
          maxIndividualError = Math.max(maxIndividualError, error);
          BigDecimal factor = entry.getValue().movePointLeft(2);
          humanFinal = humanFinal.add(BigDecimal.valueOf(h).multiply(factor));
          modelFinal = modelFinal.add(BigDecimal.valueOf(m).multiply(factor));
        }
      }
      BigDecimal caseFinalError = humanFinal.subtract(modelFinal).abs();
      accumulatedFinalError = accumulatedFinalError.add(caseFinalError);
      maxCaseFinalError = maxCaseFinalError.max(caseFinalError);
    }

    return verdict(accumulatedFinalError, size, maxIndividualError, maxCaseFinalError, limits);
  }

  /** Aplica las tres condiciones del veredicto D: MAE, nota final por caso y
   * error por dimensión. Función pura: no depende de dónde vienen los datos.
   * @param accumulatedFinalError suma de los desvíos de nota final de todos los
   *     casos
   * @param size cantidad de casos
   * @param maxIndividualError mayor error de una dimensión
   * @param maxCaseFinalError mayor desvío de la nota final de un caso
   * @param limits umbrales de la corrida
   * @return el resultado con su veredicto */
  private static Result verdict(BigDecimal accumulatedFinalError, int size, int maxIndividualError,
      BigDecimal maxCaseFinalError, Thresholds limits) {
    BigDecimal maeFinal =
        accumulatedFinalError.divide(BigDecimal.valueOf(size), MAE_SCALE, RoundingMode.HALF_UP);
    BigDecimal caseFinalError = maxCaseFinalError.setScale(MAE_SCALE, RoundingMode.HALF_UP);
    boolean passed = maeFinal.compareTo(limits.average()) <= 0
        && caseFinalError.compareTo(BigDecimal.valueOf(limits.caseFinal())) <= 0
        && maxIndividualError <= limits.dimension();
    return new Result(maeFinal, maxIndividualError, caseFinalError, passed);
  }

  /** Resultado de juzgar una corrida.
   * @param maeFinal error medio ponderado de la nota final por caso
   * @param maxIndividualError mayor error individual de una dimensión
   * @param maxCaseFinalError mayor desvío de la nota final de un caso
   * @param passed si cumple las tres condiciones del veredicto */
  public record Result(
      BigDecimal maeFinal, int maxIndividualError, BigDecimal maxCaseFinalError, boolean passed) { }

  /** Umbrales de calibración (`llm.calibration.verdict`): con qué error una
   * corrida aprueba.
   * @param average MAE máximo de la nota final por caso
   * @param caseFinal mayor desvío permitido de la nota final de cada caso
   * @param dimension mayor error individual permitido por dimensión */
  public record Thresholds(BigDecimal average, int caseFinal, int dimension) {
    /** Los umbrales no pueden ser negativos. */
    public Thresholds {
      if (average == null || average.signum() < 0 || caseFinal < 0 || dimension < 0) {
        throw new IllegalArgumentException("Threshold values must be non-negative");
      }
    }
  }
}
