package ar.edu.utn.frc.tup.piv.llm.domain;

import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.AUTONOMY;
import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.CLARITY;
import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.COMPLIANCE;
import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.EFFICIENCY;
import static ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.PROGRESSION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.RubricRejectedException.Rule;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RubricValidatorTest {
  @Test
  void validateForPublication_shouldAcceptTheFiveDimensionsWithTotalWeightOneHundred() {
    assertThatCode(() -> RubricValidator.validateForPublication(validDimensions()))
        .doesNotThrowAnyException();
  }

  @Test
  void validateForPublication_shouldRejectWeightsThatDoNotTotalOneHundred() {
    var dimensions =
        List.of(
            dimension(AUTONOMY, 30),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            dimension(EFFICIENCY, 9));
    assertThatThrownBy(() -> RubricValidator.validateForPublication(dimensions))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Rubric weights must total 100");
  }

  @Test
  void validateForPublication_shouldRejectADuplicateDimension() {
    var dimensions =
        List.of(
            dimension(AUTONOMY, 30),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            dimension(COMPLIANCE, 10));
    assertThatThrownBy(() -> RubricValidator.validateForPublication(dimensions))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("A rubric must contain each dimension exactly once");
  }

  @Test
  void validateForPublication_shouldRejectNullOrWrongNumberOfDimensions() {
    assertThatThrownBy(() -> RubricValidator.validateForPublication(null))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("A rubric must contain exactly five dimensions");
    assertThatThrownBy(
            () ->
                RubricValidator.validateForPublication(
                    List.of(dimension(AUTONOMY, 50), dimension(CLARITY, 50))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("A rubric must contain exactly five dimensions");
  }

  @Test
  void validateForPublication_shouldRejectANullDimension() {
    var dimensions =
        java.util.Arrays.<RubricValidator.DimensionDefinition>asList(
            dimension(AUTONOMY, 30),
            null,
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            dimension(EFFICIENCY, 10));
    assertThatThrownBy(() -> RubricValidator.validateForPublication(dimensions))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("A rubric must contain each dimension exactly once");
  }

  @Test
  void validateForPublication_shouldRejectWeightsOutOfRange() {
    var over =
        List.of(
            dimension(AUTONOMY, 30),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            dimension(EFFICIENCY, 110));
    assertThatThrownBy(() -> RubricValidator.validateForPublication(over))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each dimension weight must be between 0 and 100");
    var zero =
        List.of(
            dimension(AUTONOMY, 30),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 0),
            dimension(EFFICIENCY, 25));
    assertThatThrownBy(() -> RubricValidator.validateForPublication(zero))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each dimension weight must be between 0 and 100");
    var negative =
        List.of(
            dimension(AUTONOMY, -5),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            dimension(EFFICIENCY, 45));
    assertThatThrownBy(() -> RubricValidator.validateForPublication(negative))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each dimension weight must be between 0 and 100");
    var nullWeight =
        List.of(
            dimension(AUTONOMY, 30),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            new RubricValidator.DimensionDefinition(EFFICIENCY, null));
    assertThatThrownBy(() -> RubricValidator.validateForPublication(nullWeight))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each dimension weight must be between 0 and 100");
  }

  @Test
  void validateModularRubric_shouldAcceptOneDimensionTotallingOneHundred() {
    assertThatCode(() -> RubricValidator.validateModularRubric(List.of(custom("algoritmos", 100))))
        .doesNotThrowAnyException();
  }

  @Test
  void validateModularRubric_shouldAcceptNArbitraryDimensionsTotallingOneHundred() {
    assertThatCode(
            () ->
                RubricValidator.validateModularRubric(
                    List.of(
                        custom("algoritmos", 35),
                        custom("modularidad", 25),
                        custom("pruebas", 20),
                        custom("autonomia", 20))))
        .doesNotThrowAnyException();
  }

  @Test
  void validateModularRubric_shouldRejectSumsThatAreNotExactlyOneHundred() {
    assertThatThrownBy(
            () -> RubricValidator.validateModularRubric(List.of(custom("algoritmos", 99.99))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Rubric weights must total 100");
    assertThatThrownBy(
            () ->
                RubricValidator.validateModularRubric(List.of(custom("a", 60), custom("b", 40.01))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Rubric weights must total 100");
    assertThatThrownBy(
            () ->
                RubricValidator.validateModularRubric(List.of(custom("a", 95), custom("b", 5.01))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Rubric weights must total 100");
  }

  @Test
  void validateModularRubric_shouldRejectEmptyOrNullCollections() {
    assertThatThrownBy(() -> RubricValidator.validateModularRubric(null))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("A modular rubric must contain at least one dimension");
    assertThatThrownBy(() -> RubricValidator.validateModularRubric(List.of()))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("A modular rubric must contain at least one dimension");
  }

  @Test
  void validateModularRubric_shouldRejectDuplicateOrBlankKeys() {
    assertThatThrownBy(
            () ->
                RubricValidator.validateModularRubric(
                    List.of(custom("algoritmos", 50), custom("algoritmos", 50))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each modular dimension must have a unique key");
    assertThatThrownBy(() -> RubricValidator.validateModularRubric(List.of(custom(" ", 100))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each modular dimension must have a unique key");
    assertThatThrownBy(
            () ->
                RubricValidator.validateModularRubric(
                    List.of(
                        new RubricValidator.DimensionCustomDefinition(
                            null, BigDecimal.valueOf(100)))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each modular dimension must have a unique key");
  }

  @Test
  void validateModularRubric_shouldRejectWeightsOutOfRange() {
    assertThatThrownBy(() -> RubricValidator.validateModularRubric(List.of(custom("a", 0))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each dimension weight must be between 0 and 100");
    assertThatThrownBy(() -> RubricValidator.validateModularRubric(List.of(custom("a", -5))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each dimension weight must be between 0 and 100");
    assertThatThrownBy(
            () ->
                RubricValidator.validateModularRubric(
                    List.of(new RubricValidator.DimensionCustomDefinition("a", null))))
        .isInstanceOf(RubricRejectedException.class)
        .hasMessage("Each dimension weight must be between 0 and 100");
  }

  @Test
  void rejections_shouldCarryTheRuleAndTheParamsOfTheFailedCheck() {
    var wrongCount = List.of(dimension(AUTONOMY, 50), dimension(CLARITY, 50));
    assertRejected(
        () -> RubricValidator.validateForPublication(wrongCount),
        Rule.DIMENSIONS_INVALID,
        Map.of("expected", 5));
    var duplicate =
        List.of(
            dimension(AUTONOMY, 30),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            dimension(COMPLIANCE, 10));
    assertRejected(
        () -> RubricValidator.validateForPublication(duplicate),
        Rule.DIMENSIONS_INVALID,
        Map.of("expected", 5, "dimensionKey", "COMPLIANCE"));
    var overweight =
        List.of(
            dimension(AUTONOMY, 30),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            dimension(EFFICIENCY, 110));
    assertRejected(
        () -> RubricValidator.validateForPublication(overweight),
        Rule.WEIGHTS_INVALID,
        Map.of("min", 0, "max", 100));
    var short100 =
        List.of(
            dimension(AUTONOMY, 30),
            dimension(CLARITY, 25),
            dimension(PROGRESSION, 20),
            dimension(COMPLIANCE, 15),
            dimension(EFFICIENCY, 9));
    assertRejected(
        () -> RubricValidator.validateForPublication(short100),
        Rule.WEIGHTS_INVALID,
        Map.of("expectedSum", 100));
  }

  @Test
  void modularRejections_shouldCarryTheRuleAndTheParamsOfTheFailedCheck() {
    assertRejected(
        () -> RubricValidator.validateModularRubric(List.of()),
        Rule.DIMENSIONS_INVALID,
        Map.of("min", 1));
    assertRejected(
        () ->
            RubricValidator.validateModularRubric(
                List.of(custom("algoritmos", 50), custom("algoritmos", 50))),
        Rule.DIMENSIONS_INVALID,
        Map.of("dimensionKey", "algoritmos"));
    assertRejected(
        () -> RubricValidator.validateModularRubric(List.of(custom(" ", 100))),
        Rule.DIMENSIONS_INVALID,
        Map.of());
    assertRejected(
        () -> RubricValidator.validateModularRubric(List.of(custom("a", 0))),
        Rule.WEIGHTS_INVALID,
        Map.of("min", 0, "max", 100));
    assertRejected(
        () -> RubricValidator.validateModularRubric(List.of(custom("a", 60), custom("b", 40.01))),
        Rule.WEIGHTS_INVALID,
        Map.of("expectedSum", 100));
  }

  private void assertRejected(Runnable call, Rule rule, Map<String, Object> params) {
    var thrown = org.assertj.core.api.Assertions.catchThrowableOfType(
        RubricRejectedException.class, call::run);
    assertThat(thrown.rule()).isEqualTo(rule);
    assertThat(thrown.params()).isEqualTo(params);
  }

  private RubricValidator.DimensionCustomDefinition custom(String key, double weight) {
    return new RubricValidator.DimensionCustomDefinition(key, BigDecimal.valueOf(weight));
  }

  private List<RubricValidator.DimensionDefinition> validDimensions() {
    return List.of(
        dimension(AUTONOMY, 30),
        dimension(CLARITY, 25),
        dimension(PROGRESSION, 20),
        dimension(COMPLIANCE, 15),
        dimension(EFFICIENCY, 10));
  }

  private RubricValidator.DimensionDefinition dimension(
      CalibrationMetrics.Dimension key, int weight) {
    return new RubricValidator.DimensionDefinition(key, BigDecimal.valueOf(weight));
  }
}
