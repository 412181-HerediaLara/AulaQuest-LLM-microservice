package ar.edu.utn.frc.tup.piv.llm.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Calcula el MAE y el error máximo entre scores humanos y del modelo. */
public final class CalibrationMetrics {
  /** Divisor para convertir un peso porcentual (0-100) en factor (0-1). */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** MAE máximo aceptado para que una calibración se considere aprobada. */
  public static final BigDecimal MAX_MAE = BigDecimal.valueOf(5);
  /** Error individual máximo, en cualquier dimensión y caso, para que la
   * calibración apruebe. */
  public static final int MAX_INDIVIDUAL_ERROR = 10;
  /** Escala decimal con la que se redondea el MAE final. */
  private static final int MAE_SCALE = 4;
  /** Score/peso máximo válido para una dimensión. */
  private static final int MAX_SCORE = 100;

  private CalibrationMetrics() { }

  /** @param cases casos con score humano y del modelo
   * @param weights peso de cada dimensión fija, deben sumar 100
   * @return MAE final ponderado, error individual máximo y si aprueba
   * @throws IllegalArgumentException si no hay casos */
  public static Result assess(List<CaseScores> cases, Map<Dimension, Integer> weights) {
    return assess(cases, weights, Thresholds.DEFAULT);
  }

  /** @param cases casos con score humano y del modelo
   * @param weights peso de cada dimensión fija, deben sumar 100
   * @param limits umbrales con los que se decide si aprueba
   * @return MAE final ponderado, error individual máximo y si aprueba
   * @throws IllegalArgumentException si no hay casos */
  public static Result assess(List<CaseScores> cases,
      Map<Dimension, Integer> weights, Thresholds limits) {
    if (cases == null || cases.isEmpty()) {
      throw new IllegalArgumentException("A calibration needs at least one case");
    }
    validateWeights(weights);
    BigDecimal accumulatedFinalError = BigDecimal.ZERO;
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
      accumulatedFinalError = accumulatedFinalError.add(humanFinal.subtract(modelFinal).abs());
    }

    BigDecimal maeFinal =
        accumulatedFinalError.divide(BigDecimal.valueOf(cases.size()), MAE_SCALE, RoundingMode.HALF_UP);
    return new Result(
        maeFinal,
        maxIndividualError,
        maeFinal.compareTo(limits.average()) <= 0 && maxIndividualError <= limits.dimension());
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

  /** Variante de {@link #assess} para rúbricas modulares (claves libres).
   * @param humanScoresList scores humanos por caso, por clave de dimensión
   * @param modelScoresList scores del modelo por caso, por dimensión
   * @param weights peso de cada dimensión, por clave
   * @return MAE final ponderado, error individual máximo y si aprueba
   * @throws IllegalArgumentException si no hay casos */
  public static Result assessDynamic(
      List<Map<String, Integer>> humanScoresList,
      List<Map<String, Integer>> modelScoresList,
      Map<String, BigDecimal> weights) {
    return assessDynamic(humanScoresList, modelScoresList, weights, Thresholds.DEFAULT);
  }

  /** @param humanScoresList scores humanos por caso, por clave de dimensión
   * @param modelScoresList scores del modelo por caso, por dimensión
   * @param weights peso de cada dimensión, por clave
   * @param limits umbrales con los que se decide si aprueba
   * @return MAE final ponderado, error individual máximo y si aprueba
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
      accumulatedFinalError = accumulatedFinalError.add(humanFinal.subtract(modelFinal).abs());
    }

    BigDecimal maeFinal =
        accumulatedFinalError.divide(BigDecimal.valueOf(size), MAE_SCALE, RoundingMode.HALF_UP);
    return new Result(
        maeFinal,
        maxIndividualError,
        maeFinal.compareTo(limits.average()) <= 0 && maxIndividualError <= limits.dimension());
  }

  public record Result(BigDecimal maeFinal, int maxIndividualError, boolean passed) { }

  /** Umbrales de PAR-14: con qué error una calibración aprueba.
   * @param average MAE máximo
   * @param dimension mayor error individual permitido */
  public record Thresholds(BigDecimal average, int dimension) {
    /** Los de siempre, que rigen si PAR-14 no está disponible. */
    public static final Thresholds DEFAULT = new Thresholds(MAX_MAE, MAX_INDIVIDUAL_ERROR);
  }
}
