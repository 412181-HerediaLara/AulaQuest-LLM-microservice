package ar.edu.utn.frc.tup.piv.llm.domain;

import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException.Rule;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;

/** Validaciones de negocio que debe cumplir una rúbrica antes de publicarse. */
public final class RubricValidator {
  /** Peso total que debe sumar el conjunto de dimensiones de una rúbrica. */
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** Cantidad exacta de dimensiones fijas de una rúbrica. */
  private static final int FIXED_DIMENSIONS = CalibrationMetrics.Dimension.values().length;
  /** Nombre del parámetro con la cantidad esperada de dimensiones. */
  private static final String EXPECTED = "expected";
  /** Parámetros de la regla de rango de un peso. */
  private static final Map<String, Object> WEIGHT_RANGE = Map.of("min", 0, "max", 100);
  /** Parámetros de la regla del peso total. */
  private static final Map<String, Object> WEIGHT_TOTAL = Map.of("expectedSum", 100);
  /** Mensaje de la regla de rango de un peso. */
  private static final String WEIGHT_RANGE_MESSAGE =
      "Each dimension weight must be between 0 and 100";
  /** Mensaje de la regla del peso total. */
  private static final String WEIGHT_TOTAL_MESSAGE = "Rubric weights must total 100";

  private RubricValidator() { }

  /** @param dimensions las cinco dimensiones fijas de la rúbrica, con su peso
   * @throws RubricRejectedException si las dimensiones o los pesos son inválidos */
  public static void validateForPublication(Collection<DimensionDefinition> dimensions) {
    if (dimensions == null || dimensions.size() != FIXED_DIMENSIONS) {
      throw fixedDimensions("A rubric must contain exactly five dimensions", null);
    }
    var keys = EnumSet.noneOf(CalibrationMetrics.Dimension.class);
    BigDecimal total = BigDecimal.ZERO;
    for (DimensionDefinition dimension : dimensions) {
      if (dimension == null || !keys.add(dimension.key())) {
        throw fixedDimensions(
            "A rubric must contain each dimension exactly once",
            dimension == null ? null : String.valueOf(dimension.key()));
      }
      if (dimension.weight() == null
          || dimension.weight().signum() <= 0
          || dimension.weight().compareTo(ONE_HUNDRED) > 0) {
        throw new RubricRejectedException(Rule.WEIGHTS_INVALID, WEIGHT_RANGE_MESSAGE, WEIGHT_RANGE);
      }
      total = total.add(dimension.weight());
    }
    if (!keys.equals(EnumSet.allOf(CalibrationMetrics.Dimension.class))) {
      throw fixedDimensions("A rubric must contain the mandatory dimensions", null);
    }
    if (total.compareTo(ONE_HUNDRED) != 0) {
      throw new RubricRejectedException(Rule.WEIGHTS_INVALID, WEIGHT_TOTAL_MESSAGE, WEIGHT_TOTAL);
    }
  }

  /** Modular rubrics (S03-H07) admit N >= 1 free-keyed dimensions as long as
   * their weights total 100.
   * @param dimensions dimensiones libres de la rúbrica modular, con su peso
   * @throws RubricRejectedException si no hay dimensiones o los pesos son inválidos */
  public static void validateModularRubric(Collection<DimensionCustomDefinition> dimensions) {
    if (dimensions == null || dimensions.isEmpty()) {
      throw new RubricRejectedException(
          Rule.DIMENSIONS_INVALID,
          "A modular rubric must contain at least one dimension",
          Map.of("min", 1));
    }
    var keys = new HashSet<String>();
    BigDecimal total = BigDecimal.ZERO;
    for (DimensionCustomDefinition dimension : dimensions) {
      if (dimension == null
          || dimension.key() == null
          || dimension.key().isBlank()
          || !keys.add(dimension.key())) {
        throw new RubricRejectedException(
            Rule.DIMENSIONS_INVALID,
            "Each modular dimension must have a unique key",
            dimension == null || dimension.key() == null || dimension.key().isBlank()
                ? Map.of()
                : Map.of("dimensionKey", dimension.key()));
      }
      if (dimension.weight() == null
          || dimension.weight().signum() <= 0
          || dimension.weight().compareTo(ONE_HUNDRED) > 0) {
        throw new RubricRejectedException(Rule.WEIGHTS_INVALID, WEIGHT_RANGE_MESSAGE, WEIGHT_RANGE);
      }
      total = total.add(dimension.weight());
    }
    if (total.compareTo(ONE_HUNDRED) != 0) {
      throw new RubricRejectedException(Rule.WEIGHTS_INVALID, WEIGHT_TOTAL_MESSAGE, WEIGHT_TOTAL);
    }
  }

  private static RubricRejectedException fixedDimensions(String message, String dimensionKey) {
    return new RubricRejectedException(
        Rule.DIMENSIONS_INVALID,
        message,
        dimensionKey == null
            ? Map.of(EXPECTED, FIXED_DIMENSIONS)
            : Map.of(EXPECTED, FIXED_DIMENSIONS, "dimensionKey", dimensionKey));
  }

  public record DimensionDefinition(CalibrationMetrics.Dimension key, BigDecimal weight) { }

  public record DimensionCustomDefinition(String key, BigDecimal weight) { }
}
