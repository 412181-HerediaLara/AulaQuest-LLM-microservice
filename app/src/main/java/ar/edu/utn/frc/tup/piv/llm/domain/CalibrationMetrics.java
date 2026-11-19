package ar.edu.utn.frc.tup.piv.llm.domain;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels.Outcome;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
   * @return MAE final ponderado, errores máximos y si aprueba
   * @throws IllegalArgumentException si no hay casos */
  public static Result assess(List<CaseScores> cases,
      Map<Dimension, Integer> weights, Thresholds limits) {
    return assess(cases, weights, limits, Map.of());
  }

  /** Veredicto D, o por niveles si los umbrales lo piden.
   * @param cases casos con score humano y del modelo
   * @param weights peso de cada dimensión, suman 100
   * @param limits umbrales de aprobación
   * @param anchors puntajes de ancla por dimensión
   * @return MAE final ponderado, errores máximos y si aprueba */
  public static Result assess(List<CaseScores> cases,
      Map<Dimension, Integer> weights, Thresholds limits, Map<String, List<Integer>> anchors) {
    return assess(cases, weights, limits, anchors, Set.of());
  }

  // Los casos en duda no tienen nota: no entran en el error de nota final y
  // cuentan como duda, no como acierto, en el acuerdo de nivel.
  /** @param cases casos con score humano y del equipo
   * @param weights peso de cada dimensión, suman 100
   * @param limits umbrales de aprobación
   * @param anchors puntajes de ancla por dimensión
   * @param doubtfulCases casos (desde 1) en que el equipo declaró duda
   * @return MAE final ponderado, errores máximos y si aprueba */
  public static Result assess(List<CaseScores> cases,
      Map<Dimension, Integer> weights, Thresholds limits, Map<String, List<Integer>> anchors,
      Set<Integer> doubtfulCases) {
    if (cases == null || cases.isEmpty()) {
      throw new IllegalArgumentException("A calibration needs at least one case");
    }
    validateWeights(weights);
    BigDecimal accumulatedFinalError = BigDecimal.ZERO;
    BigDecimal maxCaseFinalError = BigDecimal.ZERO;
    int maxIndividualError = 0;
    int worstFinalCase = 1;
    int caseNumber = 0;

    for (CaseScores scores : cases) {
      caseNumber++;
      if (doubtfulCases.contains(caseNumber)) {
        continue;
      }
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
      if (caseFinalError.compareTo(maxCaseFinalError) > 0) {
        worstFinalCase = caseNumber;
      }
      maxCaseFinalError = maxCaseFinalError.max(caseFinalError);
    }
    Outcome compared = null;
    if (limits.levels() != null) {
      compared = CalibrationLevels.measure(
          cases.stream().map(item -> named(item.humanScores())).toList(),
          cases.stream().map(item -> named(item.modelScores())).toList(), anchors, worstFinalCase,
          doubtfulCases);
    }
    return verdict(new Totals(accumulatedFinalError, cases.size() - doubtfulCases.size(), maxIndividualError,
        maxCaseFinalError),
        limits, compared);
  }

  private static Map<String, Integer> named(Map<Dimension, Integer> scores) {
    Map<String, Integer> byName = new java.util.LinkedHashMap<>();
    scores.forEach((dimension, score) -> byName.put(dimension.name(), score));
    return byName;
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

  /** Veredicto D con dimensiones libres.
   * @param humanScoresList scores humanos por caso
   * @param modelScoresList scores del modelo por caso
   * @param weights peso de cada dimensión
   * @param limits umbrales de aprobación
   * @return MAE ponderado, errores máximos y veredicto */
  public static Result assessDynamic(
      List<Map<String, Integer>> humanScoresList,
      List<Map<String, Integer>> modelScoresList,
      Map<String, BigDecimal> weights,
      Thresholds limits) {
    return assessDynamic(humanScoresList, modelScoresList, weights, limits, Map.of());
  }

  /** @param humanScoresList scores humanos por caso
   * @param modelScoresList scores del modelo por caso
   * @param weights peso de cada dimensión
   * @param limits umbrales de aprobación
   * @param anchors puntajes de ancla
   * @return veredicto */
  public static Result assessDynamic(
      List<Map<String, Integer>> humanScoresList,
      List<Map<String, Integer>> modelScoresList,
      Map<String, BigDecimal> weights,
      Thresholds limits,
      Map<String, List<Integer>> anchors) {
    return assessDynamic(new DynamicCases(humanScoresList, modelScoresList, Set.of()), weights, limits, anchors);
  }

  /** Casos de una calibración con dimensiones libres.
   * @param human scores humanos por caso
   * @param model scores del equipo por caso
   * @param doubtfulCases casos (desde 1) en que el equipo declaró duda */
  public record DynamicCases(List<Map<String, Integer>> human, List<Map<String, Integer>> model,
      Set<Integer> doubtfulCases) { }

  /** @param cases casos con sus scores humanos y del equipo
   * @param weights peso de cada dimensión
   * @param limits umbrales de aprobación
   * @param anchors puntajes de ancla
   * @return veredicto */
  public static Result assessDynamic(
      DynamicCases cases,
      Map<String, BigDecimal> weights,
      Thresholds limits,
      Map<String, List<Integer>> anchors) {
    List<Map<String, Integer>> humanScoresList = cases.human();
    List<Map<String, Integer>> modelScoresList = cases.model();
    Set<Integer> doubtfulCases = cases.doubtfulCases();
    if (modelScoresList == null || modelScoresList.isEmpty()) {
      throw new IllegalArgumentException("A calibration needs at least one case");
    }
    BigDecimal accumulatedFinalError = BigDecimal.ZERO;
    BigDecimal maxCaseFinalError = BigDecimal.ZERO;
    int maxIndividualError = 0;
    int size = modelScoresList.size();
    int worstFinalCase = 1;

    for (int i = 0; i < size; i++) {
      if (doubtfulCases.contains(i + 1)) {
        continue;
      }
      Map<String, Integer> human =
          humanScoresList != null && i < humanScoresList.size() ? humanScoresList.get(i) : Map.of();
      CaseError error = dynamicCaseError(human, modelScoresList.get(i), weights);
      maxIndividualError = Math.max(maxIndividualError, error.maxIndividual());
      accumulatedFinalError = accumulatedFinalError.add(error.finalError());
      if (error.finalError().compareTo(maxCaseFinalError) > 0) {
        worstFinalCase = i + 1;
      }
      maxCaseFinalError = maxCaseFinalError.max(error.finalError());
    }

    Outcome compared = limits.levels() == null ? null
        : CalibrationLevels.measure(humanScoresList, modelScoresList, anchors, worstFinalCase, doubtfulCases);
    return verdict(new Totals(accumulatedFinalError, size - doubtfulCases.size(), maxIndividualError,
        maxCaseFinalError),
        limits, compared);
  }

  // Error de un caso con dimensiones libres: desvío de la nota final y mayor
  // error de una dimensión.
  private record CaseError(BigDecimal finalError, int maxIndividual) { }

  private static CaseError dynamicCaseError(
      Map<String, Integer> human, Map<String, Integer> model, Map<String, BigDecimal> weights) {
    BigDecimal humanFinal = BigDecimal.ZERO;
    BigDecimal modelFinal = BigDecimal.ZERO;
    int maxIndividual = 0;
    for (var entry : weights == null ? Map.<String, BigDecimal>of().entrySet() : weights.entrySet()) {
      int h = human.getOrDefault(entry.getKey(), 0);
      int m = model.getOrDefault(entry.getKey(), 0);
      maxIndividual = Math.max(maxIndividual, Math.abs(m - h));
      BigDecimal factor = entry.getValue().movePointLeft(2);
      humanFinal = humanFinal.add(BigDecimal.valueOf(h).multiply(factor));
      modelFinal = modelFinal.add(BigDecimal.valueOf(m).multiply(factor));
    }
    return new CaseError(humanFinal.subtract(modelFinal).abs(), maxIndividual);
  }

  /** Acumulados de la corrida.
   * @param accumulatedFinalError suma de desvíos de nota final
   * @param size cantidad de casos
   * @param maxIndividualError mayor error de una dimensión
   * @param maxCaseFinalError mayor desvío de nota final de un caso */
  private record Totals(BigDecimal accumulatedFinalError, int size, int maxIndividualError,
      BigDecimal maxCaseFinalError) { }

  // Con los umbrales por puntos aplica las tres condiciones del veredicto D:
  // MAE, nota final por caso y error por dimensión. Con los umbrales por
  // niveles y notas comparables, aplica el acuerdo de nivel, la distancia
  // máxima de nivel y la nota final por caso; sin anclas comparables vuelve
  // al veredicto por puntos. Función pura: no depende del origen de los datos.
  private static Result verdict(Totals totals, Thresholds limits, Outcome compared) {
    BigDecimal maeFinal = totals.size() == 0 ? BigDecimal.ZERO.setScale(MAE_SCALE)
        : totals.accumulatedFinalError().divide(BigDecimal.valueOf(totals.size()), MAE_SCALE, RoundingMode.HALF_UP);
    BigDecimal caseFinalError = totals.maxCaseFinalError().setScale(MAE_SCALE, RoundingMode.HALF_UP);
    if (compared != null) {
      return new Result(maeFinal, totals.maxIndividualError(), caseFinalError,
          limits.levels().met(compared, caseFinalError), compared);
    }
    boolean passed = maeFinal.compareTo(limits.average()) <= 0
        && caseFinalError.compareTo(BigDecimal.valueOf(limits.caseFinal())) <= 0
        && totals.maxIndividualError() <= limits.dimension();
    return new Result(maeFinal, totals.maxIndividualError(), caseFinalError, passed);
  }

  /** Resultado de juzgar una corrida.
   * @param maeFinal error medio ponderado de la nota final por caso
   * @param maxIndividualError mayor error individual de una dimensión
   * @param maxCaseFinalError mayor desvío de la nota final de un caso
   * @param passed si cumple las tres condiciones del veredicto
   * @param levels lo medido por nivel, {@code null} si fue por puntos */
  public record Result(BigDecimal maeFinal, int maxIndividualError, BigDecimal maxCaseFinalError,
      boolean passed, Outcome levels) {
    /** Resultado juzgado por puntos.
     * @param maeParam error medio ponderado de la nota final por caso
     * @param individualParam mayor error individual de una dimensión
     * @param caseParam mayor desvío de la nota final de un caso
     * @param passedParam si cumple las tres condiciones del veredicto */
    public Result(BigDecimal maeParam, int individualParam, BigDecimal caseParam, boolean passedParam) {
      this(maeParam, individualParam, caseParam, passedParam, null);
    }
  }

  /** Umbrales de calibración (`llm.calibration.verdict`): con qué error una
   * corrida aprueba.
   * @param average MAE máximo de la nota final por caso
   * @param caseFinal mayor desvío permitido de la nota final de cada caso
   * @param dimension mayor error individual permitido por dimensión
   * @param levels condiciones por niveles, {@code null} = por puntos */
  public record Thresholds(BigDecimal average, int caseFinal, int dimension, CalibrationLevels.Rule levels) {
    /** Umbrales por puntos.
     * @param averageParam MAE máximo de la nota final por caso
     * @param caseParam mayor desvío permitido de la nota final de cada caso
     * @param dimensionParam mayor error individual permitido por dimensión */
    public Thresholds(BigDecimal averageParam, int caseParam, int dimensionParam) {
      this(averageParam, caseParam, dimensionParam, null);
    }

    /** Los umbrales no pueden ser negativos. */
    public Thresholds {
      if (average == null || average.signum() < 0 || caseFinal < 0 || dimension < 0) {
        throw new IllegalArgumentException("Threshold values must be non-negative");
      }
    }
  }
}
