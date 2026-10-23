package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator.DimensionCustomDefinition;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator.DimensionDefinition;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RubricRulesTest {

  @Test
  void acceptsAValidFixedRubric() {
    assertThatCode(() -> RubricRules.validateForPublication(fixed(30, 25, 20, 15, 10)))
        .doesNotThrowAnyException();
  }

  @Test
  void aWrongDimensionCountAnswersCodedDimensionsInvalidWith422() {
    assertThatThrownBy(() -> RubricRules.validateForPublication(List.of()))
        .hasMessage("A rubric must contain exactly five dimensions")
        .satisfies(error -> assertCoded(
            error,
            "LLM_RUBRIC_DIMENSIONS_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("expected", 5)));
  }

  @Test
  void aDuplicatedDimensionNamesTheOffendingKey() {
    var duplicated = List.of(
        def(Dimension.AUTONOMY, 30), def(Dimension.CLARITY, 25), def(Dimension.PROGRESSION, 20),
        def(Dimension.COMPLIANCE, 15), def(Dimension.COMPLIANCE, 10));
    assertThatThrownBy(() -> RubricRules.validateForPublication(duplicated))
        .satisfies(error -> assertCoded(
            error,
            "LLM_RUBRIC_DIMENSIONS_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("expected", 5, "dimensionKey", "COMPLIANCE")));
  }

  @Test
  void aWeightOutOfRangeAnswersCodedWeightsInvalidWith422() {
    assertThatThrownBy(() -> RubricRules.validateForPublication(fixed(30, 25, 20, 15, 110)))
        .hasMessage("Each dimension weight must be between 0 and 100")
        .satisfies(error -> assertCoded(
            error,
            "LLM_RUBRIC_WEIGHTS_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("min", 0, "max", 100)));
  }

  @Test
  void aWrongTotalNamesTheExpectedSum() {
    assertThatThrownBy(() -> RubricRules.validateForPublication(fixed(30, 25, 20, 15, 9)))
        .hasMessage("Rubric weights must total 100")
        .satisfies(error -> assertCoded(
            error,
            "LLM_RUBRIC_WEIGHTS_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("expectedSum", 100)));
  }

  @Test
  void modularRubricsAnswerTheSameCodes() {
    assertThatCode(() -> RubricRules.validateModularRubric(List.of(custom("a", 100))))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> RubricRules.validateModularRubric(List.of()))
        .hasMessage("A modular rubric must contain at least one dimension")
        .satisfies(error -> assertCoded(
            error,
            "LLM_RUBRIC_DIMENSIONS_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("min", 1)));
    assertThatThrownBy(() -> RubricRules.validateModularRubric(List.of(custom("a", 50))))
        .satisfies(error -> assertCoded(
            error,
            "LLM_RUBRIC_WEIGHTS_INVALID",
            HttpStatus.UNPROCESSABLE_ENTITY,
            Map.of("expectedSum", 100)));
  }

  private static List<DimensionDefinition> fixed(int a, int b, int c, int d, int e) {
    return List.of(
        def(Dimension.AUTONOMY, a), def(Dimension.CLARITY, b), def(Dimension.PROGRESSION, c),
        def(Dimension.COMPLIANCE, d), def(Dimension.EFFICIENCY, e));
  }

  private static DimensionDefinition def(Dimension key, int weight) {
    return new DimensionDefinition(key, BigDecimal.valueOf(weight));
  }

  private static DimensionCustomDefinition custom(String key, int weight) {
    return new DimensionCustomDefinition(key, BigDecimal.valueOf(weight));
  }
}
