package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

// Registro 2026-11-12: reglas y cálculo de las penalizaciones.
class GradingPenaltiesTest {

  private static final BigDecimal THRESHOLD = GradingCriteria.DEFAULT_CORRECT_THRESHOLD;
  private static final GradingCriteria.Trace TRACE = new GradingCriteria.Trace("m", "v2");

  private static GradingPenalty penalty(String key, String weight) {
    return new GradingPenalty(key, "Nombre " + key, "Regla " + key, new BigDecimal(weight));
  }

  private static GradingCriteria.Scored breach(double value) {
    return new GradingCriteria.Scored(value, "Por qué.");
  }

  private static RubricEvaluation text(boolean correct, double score) {
    return new RubricEvaluation(correct, score, "Justificación.", "m", "open-answer-rubric-v1");
  }

  @Test
  void validPenaltiesHaveNoProblems() {
    var items = List.of(penalty("a", "30"), penalty("b", "30.5"), penalty("c", "39.5"));

    assertThat(GradingPenalties.problems(items, List.of(), null)).isEmpty();
    assertThat(new GradingPenalties(items).items()).hasSize(3);
  }

  @Test
  void theWeightsMayAddUpToLessThanAHundredButNotMore() {
    assertThat(GradingPenalties.problems(List.of(penalty("a", "60")), List.of(), null)).isEmpty();
    assertThat(GradingPenalties.problems(List.of(penalty("a", "60"), penalty("b", "40.01")), List.of(), null))
        .containsExactly("los pesos de penalties no pueden sumar más de 100");
  }

  @Test
  void eachPenaltyIsCheckedWithItsPath() {
    var items = new ArrayList<GradingPenalty>();
    items.add(new GradingPenalty("Mal", " ", null, BigDecimal.ZERO));
    items.add(null);
    items.add(new GradingPenalty("b", "n".repeat(101), "d".repeat(1001), new BigDecimal("100.01")));
    items.add(new GradingPenalty("b", "Nombre", "Regla", new BigDecimal("1").movePointLeft(101)));

    assertThat(GradingPenalties.problems(items, List.of(), null)).containsExactly(
        "penalties[0].key necesita de 1 a 40 letras minúsculas, dígitos o _",
        "penalties[0].name es obligatorio",
        "penalties[0].description es obligatorio",
        "penalties[0].weight tiene que ser mayor que 0 y hasta 100",
        "penalties[1] es obligatorio",
        "penalties[2].name supera los 100 caracteres",
        "penalties[2].description supera los 1000 caracteres",
        "penalties[2].weight tiene que ser mayor que 0 y hasta 100",
        "penalties[3].key se repite",
        "penalties[3].weight supera los 100 decimales");
  }

  @Test
  void needsFromOneToTenPenalties() {
    String expected = "penalties necesita de 1 a 10 penalizaciones";
    assertThat(GradingPenalties.problems(null, List.of(), null)).containsExactly(expected);
    assertThat(GradingPenalties.problems(List.of(), List.of(), null)).containsExactly(expected);
    var eleven = new ArrayList<GradingPenalty>();
    for (int index = 0; index < 11; index++) {
      eleven.add(penalty("p" + index, "1"));
    }
    assertThat(GradingPenalties.problems(eleven, List.of(), null)).containsExactly(expected);
    assertThatThrownBy(() -> new GradingPenalties(List.of())).hasMessage(expected);
  }

  @Test
  void aKeyCannotRepeatACriterionKey() {
    var criteria = new ArrayList<GradingCriterion>();
    criteria.add(new GradingCriterion("concepto", "C", "D", BigDecimal.TEN));
    criteria.add(null);
    criteria.add(new GradingCriterion(null, null, null, null));

    assertThat(GradingPenalties.problems(List.of(penalty("concepto", "10")), criteria, null))
        .containsExactly("penalties[0].key se repite con la de un criterio");
  }

  // El tope de 4000 es conjunto; si los criterios solos ya lo pasan, el motivo lo da GradingCriteria.
  @Test
  void theTextCountsInTheJointLimit() {
    var long1 = new GradingPenalty("a", "n", "d".repeat(1000), BigDecimal.ONE);
    var criteria = List.of(new GradingCriterion("c", "n", "d".repeat(1000), BigDecimal.TEN));
    String instructions = "g".repeat(2000);

    assertThat(GradingPenalties.problems(List.of(long1), criteria, instructions)).containsExactly(
        "los nombres y descripciones de penalties junto con criteria y grading_instructions superan los "
            + "4000 caracteres");
    assertThat(GradingPenalties.problems(List.of(long1), criteria, "g".repeat(3500))).isEmpty();
    assertThat(GradingPenalties.problems(List.of(penalty("a", "1")), List.of(), "g".repeat(3900))).isEmpty();
  }

  // D1 y D2: 0.8 - 0.30 x 1 - 0.20 x 0.25 = 0.45 de la pregunta, no de lo obtenido.
  @Test
  void eachBreachDiscountsItsShareOfTheWholeQuestion() {
    var penalties = new GradingPenalties(List.of(penalty("a", "30"), penalty("b", "20")));

    RubricEvaluation net = penalties.applyTo(text(true, 0.8), Map.of("a", breach(1), "b", breach(0.25)),
        THRESHOLD);

    assertThat(net.rubricScore()).isEqualTo(0.8);
    assertThat(net.score()).isEqualTo(0.45);
    assertThat(net.penalties()).extracting(PenaltyScore::deduction).containsExactly(0.3, 0.05);
    assertThat(net.penalties()).extracting(PenaltyScore::breach).containsExactly(1.0, 0.25);
    assertThat(net.promptVersion()).isEqualTo("open-answer-rubric-v1-p1");
    assertThat(net.justification()).isEqualTo("Justificación.");
  }

  // Cero por la rúbrica y penalizado: queda en cero, nunca negativo.
  @Test
  void theNetNeverGoesBelowZero() {
    var penalties = new GradingPenalties(List.of(penalty("a", "100")));

    assertThat(penalties.applyTo(text(false, 0), Map.of("a", breach(1)), THRESHOLD).score()).isZero();
    assertThat(penalties.applyTo(text(true, 0.4), Map.of("a", breach(1)), THRESHOLD).score()).isZero();
  }

  // Rúbrica de texto: una penalización solo puede apagar el correct del modelo.
  @Test
  void withATextRubricAPenaltyOnlyTurnsCorrectOff() {
    var penalties = new GradingPenalties(List.of(penalty("a", "10")));

    assertThat(penalties.applyTo(text(true, 0.5), Map.of("a", breach(0)), THRESHOLD).correct()).isTrue();
    assertThat(penalties.applyTo(text(true, 0.9), Map.of("a", breach(1)), THRESHOLD).correct()).isTrue();
    assertThat(penalties.applyTo(text(true, 0.6), Map.of("a", breach(1)), THRESHOLD).correct()).isFalse();
    assertThat(penalties.applyTo(text(false, 1), Map.of("a", breach(0)), THRESHOLD).correct()).isFalse();
  }

  // Rúbrica de texto debajo del umbral: el umbral no rige el veredicto del
  // modelo, así que un descuento mínimo no lo da vuelta. El umbral se mira
  // redondeado a un decimal, como con criterios: 0.55 ya lo alcanza.
  @Test
  void withATextRubricBelowTheThresholdAPenaltyKeepsTheModelVerdict() {
    var penalties = new GradingPenalties(List.of(penalty("a", "1")));

    assertThat(penalties.applyTo(text(true, 0.5), Map.of("a", breach(0.1)), THRESHOLD).correct()).isTrue();
    assertThat(penalties.applyTo(text(true, 0.5), Map.of("a", breach(0)), THRESHOLD).correct()).isTrue();
    assertThat(penalties.applyTo(text(false, 0.5), Map.of("a", breach(0.1)), THRESHOLD).correct()).isFalse();
    assertThat(penalties.applyTo(text(true, 0.55), Map.of("a", breach(0.1)), THRESHOLD).correct()).isFalse();
    assertThat(penalties.applyTo(text(true, 0.6), Map.of("a", breach(1)), THRESHOLD).correct()).isTrue();
    assertThat(penalties.applyTo(text(true, 0.6), Map.of("a", breach(1)), THRESHOLD).score()).isEqualTo(0.59);
  }

  // Con criterios correct sale del neto, con la misma regla del umbral.
  @Test
  void withCriteriaCorrectIsDecidedOnTheNet() {
    var penalties = new GradingPenalties(List.of(penalty("a", "20")));
    var criteria = List.of(new CriterionScore("c", "C", BigDecimal.valueOf(100), 0.8, "Bien."));
    var rubric = new RubricEvaluation(true, 0.8, "J.", "m", "open-answer-rubric-v2", criteria);

    assertThat(penalties.applyTo(rubric, Map.of("a", breach(0.5)), THRESHOLD).correct()).isTrue();
    assertThat(penalties.applyTo(rubric, Map.of("a", breach(1)), THRESHOLD).correct()).isTrue();
    assertThat(penalties.applyTo(rubric, Map.of("a", breach(1)), new BigDecimal("0.7")).correct()).isFalse();
  }

  @Test
  void theModelHasToAnswerExactlyThePenaltiesAsked() {
    var penalties = new GradingPenalties(List.of(penalty("a", "10"), penalty("b", "10")));

    assertThatThrownBy(() -> penalties.applyTo(text(true, 1), Map.of("a", breach(0)), THRESHOLD))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> penalties.applyTo(text(true, 1), null, THRESHOLD))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> penalties.applyTo(text(true, 1),
        Map.of("a", breach(0), "b", breach(2)), THRESHOLD)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> penalties.applyTo(text(true, 1), Collections.emptyMap(), BigDecimal.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void anEvaluationKeepsTheRubricScoreOnlyWithPenalties() {
    var score = new PenaltyScore("a", "A", new BigDecimal("10.00"), 1, 0.1, "Por qué.");
    assertThat(score.weight()).isEqualTo(new BigDecimal("10"));
    assertThat(new PenaltyScore("a", "A", new BigDecimal("1E+1"), 1, 0.1, "J").weight().toPlainString())
        .isEqualTo("10");

    assertThatThrownBy(() -> new RubricEvaluation(true, 0.5, "J", "m", "v", List.of(), 0.5, List.of()))
        .hasMessageContaining("solo con penalizaciones");
    assertThatThrownBy(() -> new RubricEvaluation(true, 0.5, "J", "m", "v", List.of(), null, List.of(score)))
        .hasMessageContaining("solo con penalizaciones");
    assertThatThrownBy(() -> new RubricEvaluation(true, 0.6, "J", "m", "v", List.of(), 0.5, List.of(score)))
        .hasMessageContaining("no es menor que el neto");
    assertThatThrownBy(() -> new RubricEvaluation(true, 0.5, "J", "m", "v", List.of(), 1.5, List.of(score)))
        .hasMessageContaining("no es menor que el neto");
    assertThatThrownBy(() -> new RubricEvaluation(true, 0.5, "J", "m", "v", List.of(), Double.NaN,
        List.of(score))).hasMessageContaining("no es menor que el neto");
    assertThatThrownBy(() -> new RubricEvaluation(true, 0.5, "J", "m", "v", List.of(), -0.1,
        List.of(score))).hasMessageContaining("no es menor que el neto");
    assertThatThrownBy(() -> new RubricEvaluation(true, 0.4, "J", "m", "v", List.of(), 0.5,
        List.of(score, score))).hasMessageContaining("una sola vez");
  }

  @Test
  void aPenaltyScoreChecksItsRanges() {
    BigDecimal ten = BigDecimal.TEN;
    assertThatThrownBy(() -> new PenaltyScore("a", "A", ten, -0.1, 0, "J")).hasMessageContaining("incumplimiento");
    assertThatThrownBy(() -> new PenaltyScore("a", "A", ten, Double.NaN, 0, "J"))
        .hasMessageContaining("incumplimiento");
    assertThatThrownBy(() -> new PenaltyScore("a", "A", ten, 1, 1.1, "J")).hasMessageContaining("descuento");
    assertThatThrownBy(() -> new PenaltyScore("a", "A", ten, 1, Double.NaN, "J")).hasMessageContaining("descuento");
    assertThatThrownBy(() -> new PenaltyScore("a", "A", ten, 1, -1, "J")).hasMessageContaining("descuento");
    assertThatThrownBy(() -> new PenaltyScore("a", "A", ten, 1, 0.1, " ")).hasMessageContaining("justificación");
    assertThatThrownBy(() -> new PenaltyScore("a", "A", ten, 1, 0.1, null)).hasMessageContaining("justificación");
    assertThatThrownBy(() -> new PenaltyScore("a", "A", ten, 1, 0.1, "j".repeat(1001)))
        .hasMessageContaining("justificación");
  }
}
