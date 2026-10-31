package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

// Registro 2026-10-31: criterios con nombre, descripción y peso, total
// ponderado y decisión con el total redondeado a un decimal.
class GradingCriteriaTest {

  private static final BigDecimal THRESHOLD = GradingCriteria.DEFAULT_CORRECT_THRESHOLD;
  private static final GradingCriteria.Trace TRACE = new GradingCriteria.Trace("modelo", "open-answer-rubric-v2");

  private static GradingCriterion criterion(String key, String weight) {
    return new GradingCriterion(key, "Nombre " + key, "Qué evalúa " + key, new BigDecimal(weight));
  }

  private static GradingCriteria sixtyForty() {
    return new GradingCriteria(List.of(criterion("concepto", "60"), criterion("ejemplo", "40")));
  }

  private static GradingCriteria.Scored scored(double score) {
    return new GradingCriteria.Scored(score, "Por qué.");
  }

  @Test
  void validCriteriaHaveNoProblemsAndAcceptDecimalWeights() {
    var items = List.of(criterion("a", "33.3"), criterion("b", "33.3"), criterion("c", "33.4"));

    assertThat(GradingCriteria.problems(items, "Instrucción general")).isEmpty();
    assertThat(new GradingCriteria(items).items()).hasSize(3);
  }

  @Test
  void extremeWeightScalesAreRejectedQuicklyAndTheLimitIsAccepted() {
    for (String weight : List.of("1E-100000000", "1E-2000000000")) {
      assertTimeoutPreemptively(Duration.ofSeconds(30), () ->
          assertThat(GradingCriteria.problems(List.of(criterion("a", weight)), null))
              .containsExactly("criteria[0].weight supera los 100 decimales"));
    }
    assertThat(GradingCriteria.problems(List.of(criterion("a", "0." + "0".repeat(99) + "1"),
        criterion("b", "99." + "9".repeat(100))), null)).isEmpty();
  }

  @Test
  void theCountMustBeFromOneToTen() {
    List<GradingCriterion> eleven = new ArrayList<>();
    for (int i = 0; i < 11; i++) {
      eleven.add(criterion("c" + i, "1"));
    }

    assertThat(GradingCriteria.problems(null, null)).containsExactly("criteria necesita de 1 a 10 criterios");
    assertThat(GradingCriteria.problems(List.of(), null)).containsExactly("criteria necesita de 1 a 10 criterios");
    assertThat(GradingCriteria.problems(eleven, null)).containsExactly("criteria necesita de 1 a 10 criterios");
  }

  @Test
  void eachCriterionIsCheckedWithItsPath() {
    var items = Arrays.asList(
        new GradingCriterion("Mayúscula", " ", null, BigDecimal.ZERO),
        null,
        new GradingCriterion("ok", "n".repeat(101), "d".repeat(1001), new BigDecimal("100.01")));

    assertThat(GradingCriteria.problems(items, null)).containsExactly(
        "criteria[0].key necesita de 1 a 40 letras minúsculas, dígitos o _",
        "criteria[0].name es obligatorio",
        "criteria[0].description es obligatorio",
        "criteria[0].weight tiene que ser mayor que 0 y hasta 100",
        "criteria[1] es obligatorio",
        "criteria[2].name supera los 100 caracteres",
        "criteria[2].description supera los 1000 caracteres",
        "criteria[2].weight tiene que ser mayor que 0 y hasta 100");
  }

  @Test
  void keysCannotRepeatAndWeightsMustAddUpToExactlyOneHundred() {
    assertThat(GradingCriteria.problems(List.of(criterion("a", "50"), criterion("a", "50")), null))
        .containsExactly("criteria[1].key se repite");
    assertThat(GradingCriteria.problems(List.of(criterion("a", "50"), criterion("b", "49.99")), null))
        .containsExactly("los pesos de criteria tienen que sumar 100");
  }

  // Los topes se cuentan en code points, como en Tema 04: un emoji es uno.
  @Test
  void textLimitsCountCodePointsAndIncludeTheGeneralInstruction() {
    var emojiName = new GradingCriterion("a", "😀".repeat(100), "d", new BigDecimal("100"));
    assertThat(GradingCriteria.problems(List.of(emojiName), null)).isEmpty();

    var item = new GradingCriterion("a", "n", "d".repeat(1000), new BigDecimal("100"));
    assertThat(GradingCriteria.problems(List.of(item), "g".repeat(2999))).isEmpty();
    assertThat(GradingCriteria.problems(List.of(item), "g".repeat(3000))).containsExactly(
        "los nombres y descripciones de criteria junto con grading_instructions superan los 4000 caracteres");
  }

  @Test
  void theConstructorRejectsInvalidCriteria() {
    assertThatThrownBy(() -> new GradingCriteria(List.of(criterion("a", "50"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("los pesos de criteria tienen que sumar 100");
  }

  // 0,6 × 0,9 + 0,4 × 0,45 = 0,72; el score viaja sin redondear.
  @Test
  void theScoreIsTheWeightedTotalAndKeepsTheCriteriaOrder() {
    var evaluation = sixtyForty().evaluation(
        Map.of("ejemplo", scored(0.45), "concepto", scored(0.9)), "General.", THRESHOLD, TRACE);

    assertThat(evaluation.score()).isEqualTo(0.72);
    assertThat(evaluation.correct()).isTrue();
    assertThat(evaluation.criteria()).extracting(CriterionScore::key).containsExactly("concepto", "ejemplo");
    assertThat(evaluation.criteria().get(0).weight()).isEqualByComparingTo("60");
    assertThat(evaluation.promptVersion()).isEqualTo("open-answer-rubric-v2");
    assertThat(evaluation.model()).isEqualTo("modelo");
  }

  // Decisión del usuario: desde 0,55 redondea a 0,6 y es correcta; debajo, 0,5.
  @Test
  void theDecisionRoundsTheTotalToOneDecimalHalfUp() {
    var single = new GradingCriteria(List.of(criterion("unico", "100")));

    var justBelow = single.evaluation(Map.of("unico", scored(0.549)), "G.", THRESHOLD, TRACE);
    var atHalf = single.evaluation(Map.of("unico", scored(0.55)), "G.", THRESHOLD, TRACE);

    assertThat(justBelow.correct()).isFalse();
    assertThat(justBelow.score()).isEqualTo(0.549);
    assertThat(atHalf.correct()).isTrue();
    assertThat(atHalf.score()).isEqualTo(0.55);
  }

  // En double, 0,55 de dos criterios podría quedar en 0,5499…; en decimal es exacto.
  @Test
  void theTotalIsExactEvenWhenDoublesWouldDrift() {
    var criteria = new GradingCriteria(List.of(criterion("a", "70"), criterion("b", "30")));

    var evaluation = criteria.evaluation(Map.of("a", scored(0.5), "b", scored(0.6666666666666667)),
        "G.", THRESHOLD, TRACE);

    assertThat(evaluation.correct()).isTrue();
    assertThat(GradingCriteria.meets(new BigDecimal("0.55"), THRESHOLD)).isTrue();
    assertThat(GradingCriteria.meets(new BigDecimal("0.5499999"), THRESHOLD)).isFalse();
  }

  @Test
  void theThresholdIsConfigurableWithinItsRange() {
    assertThat(GradingCriteria.meets(new BigDecimal("0.66"), new BigDecimal("0.7"))).isTrue();
    assertThat(GradingCriteria.meets(new BigDecimal("0.64"), new BigDecimal("0.7"))).isFalse();
    for (BigDecimal bad : Arrays.asList(null, BigDecimal.ZERO, new BigDecimal("1.01"))) {
      assertThatThrownBy(() -> GradingCriteria.requireThreshold(bad))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void theModelMustScoreExactlyTheRequestedCriteria() {
    var criteria = sixtyForty();

    assertThatThrownBy(() -> criteria.evaluation(Map.of("concepto", scored(1)), "G.", THRESHOLD, TRACE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> criteria.evaluation(
        Map.of("concepto", scored(1), "ejemplo", scored(1), "otro", scored(1)), "G.", THRESHOLD, TRACE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> criteria.evaluation(null, "G.", THRESHOLD, TRACE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> criteria.evaluation(
        Map.of("concepto", scored(1.2), "ejemplo", scored(1)), "G.", THRESHOLD, TRACE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aCriterionScoreNeedsAValidScoreAndJustification() {
    var weight = BigDecimal.TEN;
    assertThatThrownBy(() -> new CriterionScore("a", "A", weight, Double.NaN, "J"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CriterionScore("a", "A", weight, -0.1, "J"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CriterionScore("a", "A", weight, 0.5, " "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CriterionScore("a", "A", weight, 0.5, "j".repeat(1001)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CriterionScore("a", "A", weight, 0.5, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theWeightIsNormalizedWithoutScientificNotation() {
    assertThat(new CriterionScore("a", "A", new BigDecimal("1E+2"), 1, "J").weight()).hasToString("100");
    assertThat(new CriterionScore("a", "A", new BigDecimal("33.30"), 1, "J").weight()).hasToString("33.3");
  }

  @Test
  void anEvaluationCannotScoreTheSameCriterionTwice() {
    var once = new CriterionScore("a", "A", BigDecimal.TEN, 1, "J");

    assertThatThrownBy(() -> new RubricEvaluation(true, 1, "J", "m", "v2", List.of(once, once)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Cada criterio se puntúa una sola vez");
  }

  @Test
  void anEvaluationWithoutCriteriaReadsAsAnEmptyList() {
    assertThat(new RubricEvaluation(true, 1, "J", "m", "v1").criteria()).isEmpty();
    assertThat(new RubricEvaluation(true, 1, "J", "m", "v1", null).criteria()).isEmpty();
    assertThat(new RubricEvaluation(true, 1, "J", "m", "v1", Collections.emptyList()).criteria()).isEmpty();
  }

  @Test
  void theTraceNeedsModelAndPromptVersion() {
    assertThatThrownBy(() -> new GradingCriteria.Trace(null, "v2")).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new GradingCriteria.Trace("m", null)).isInstanceOf(NullPointerException.class);
  }
}
