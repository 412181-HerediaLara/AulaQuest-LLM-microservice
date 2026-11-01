package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * Parámetros del reparto: porcentajes o, si viene, la distribución exacta.
 * @param total cantidad de preguntas
 * @param typePercent porcentaje entero por tipo; suma 100
 * @param difficultyPercent porcentaje entero por dificultad; suma 100
 * @param distribution cantidades por tipo y dificultad; vacía si no se pidió
 */
public record PlanRequest(
    int total,
    Map<QuestionType, Integer> typePercent,
    Map<Difficulty, Integer> difficultyPercent,
    List<TypeDistribution> distribution) {

  /** Porcentaje total de cada proporción derivada. */
  private static final int FULL_PERCENT = 100;

  /** Copia defensiva, con la distribución en un orden que no depende del pedido. */
  public PlanRequest {
    typePercent = copyOrEmpty(typePercent);
    difficultyPercent = copyOrEmpty(difficultyPercent);
    distribution = sortedByType(distribution);
  }

  /**
   * Reparto por porcentajes, sin distribución.
   *
   * @param totalParam cantidad de preguntas
   * @param typePercentParam porcentaje entero por tipo
   * @param difficultyPercentParam porcentaje entero por dificultad
   */
  public PlanRequest(
      int totalParam,
      Map<QuestionType, Integer> typePercentParam,
      Map<Difficulty, Integer> difficultyPercentParam) {
    this(totalParam, typePercentParam, difficultyPercentParam, List.of());
  }

  /**
   * Reparto exacto, con porcentajes derivados para el contrato y las columnas.
   *
   * @param total cantidad de preguntas
   * @param distribution cantidades por tipo y dificultad
   * @return el plan con su distribución
   */
  public static PlanRequest ofDistribution(int total, List<TypeDistribution> distribution) {
    Map<QuestionType, Long> byType = new EnumMap<>(QuestionType.class);
    distribution.stream()
        .filter(row -> row.type() != null)
        .forEach(row -> byType.merge(row.type(), positive(row.total()), Long::sum));
    return new PlanRequest(
        total,
        percents(byType),
        percents(weightsByDifficulty(distribution)),
        distribution);
  }

  private static List<TypeDistribution> sortedByType(List<TypeDistribution> rows) {
    return rows == null
        ? List.of()
        : rows.stream()
            .sorted(
                Comparator.comparing(
                    TypeDistribution::type, Comparator.nullsLast(Comparator.naturalOrder())))
            .toList();
  }

  private static Map<Difficulty, Long> weightsByDifficulty(List<TypeDistribution> distribution) {
    Map<Difficulty, Long> weights = new LinkedHashMap<>();
    Arrays.stream(Difficulty.values())
        .forEach(
            difficulty ->
                weights.put(difficulty, sum(distribution, row -> row.count(difficulty))));
    return weights;
  }

  private static long sum(List<TypeDistribution> rows, ToIntFunction<TypeDistribution> count) {
    return rows.stream().mapToLong(row -> positive(count.applyAsInt(row))).sum();
  }

  private static long positive(int value) {
    return Math.max(0, value);
  }

  // Sin nada pedido no hay porcentajes: la validación de la distribución lo rechaza.
  private static <K> Map<K, Integer> percents(Map<K, Long> weights) {
    boolean empty = weights.values().stream().allMatch(weight -> weight == 0);
    return empty ? Map.of() : Apportionment.largestRemainder(FULL_PERCENT, weights);
  }

  private static <K> Map<K, Integer> copyOrEmpty(Map<K, Integer> map) {
    return map == null ? Map.of() : Map.copyOf(map);
  }
}
