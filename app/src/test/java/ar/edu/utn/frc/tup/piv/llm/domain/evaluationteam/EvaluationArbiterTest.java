package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** El árbitro puro: detecta desacuerdos de nivel y solo decide citando una regla vigente, o duda. */
class EvaluationArbiterTest {
  private static final TurnCitation CITE = new TurnCitation(1, "no sé cómo seguir");
  private static final ArbiterRule R1 = new ArbiterRule("R1", "clarity", "Si hay pregunta concreta, nivel high");
  private static final ArbiterRule GENERAL = new ArbiterRule("G1", null, "Ante la duda, pesa la autonomía");

  private static TeamEvaluation evaluation(EvaluationLevel autonomy, int aScore,
      EvaluationLevel clarity, int cScore) {
    return TeamEvaluation.of(List.of(
        new DimensionVerdict("autonomy", autonomy, aScore, CITE),
        new DimensionVerdict("clarity", clarity, cScore, CITE)));
  }

  @Test
  void whenBothAgreeOnEveryLevelThereIsNothingToArbitrateAndScoresAreNotCompared() {
    var a = evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.LOW, 10);
    var b = evaluation(EvaluationLevel.HIGH, 70, EvaluationLevel.LOW, 30);

    var disagreements = EvaluationArbiter.disagreements(a, b, List.of(R1));

    assertThat(disagreements).isEmpty();
    assertThat(EvaluationArbiter.needsModel(disagreements)).isFalse();
    assertThat(EvaluationArbiter.decide(disagreements, Map.of()).agreed()).isTrue();
  }

  @Test
  void aDisagreementResolvedWithAValidRuleIsChosenAndNeverAveraged() {
    var a = evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.HIGH, 80);
    var b = evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.LOW, 20);
    var disagreements = EvaluationArbiter.disagreements(a, b, List.of(R1, GENERAL));

    assertThat(disagreements).extracting(Disagreement::dimension).containsExactly("clarity");
    assertThat(disagreements.get(0).rules()).containsExactly(R1, GENERAL);
    assertThat(EvaluationArbiter.needsModel(disagreements)).isTrue();

    var result = EvaluationArbiter.decide(disagreements,
        Map.of("clarity", new ArbiterDecision.Chosen(ArbiterSide.A, "R1")));

    assertThat(result.decisions()).containsExactly(
        Map.entry("clarity", new ArbiterDecision.Chosen(ArbiterSide.A, "R1")));
    assertThat(result.hasDoubt()).isFalse();
  }

  @Test
  void aCitedRuleThatDoesNotExistBecomesDoubt() {
    var disagreements = EvaluationArbiter.disagreements(
        evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.HIGH, 80),
        evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.LOW, 20), List.of(R1));

    var result = EvaluationArbiter.decide(disagreements,
        Map.of("clarity", new ArbiterDecision.Chosen(ArbiterSide.B, "R99")));

    assertThat(result.decisions().get("clarity")).isInstanceOfSatisfying(ArbiterDecision.Doubt.class,
        doubt -> assertThat(doubt.reason()).contains("R99"));
    assertThat(result.doubtful()).containsExactly("clarity");
  }

  @Test
  void aRuleOfAnotherDimensionDoesNotResolveThisOne() {
    var otherRule = new ArbiterRule("R5", "autonomy", "regla de autonomía");
    var disagreements = EvaluationArbiter.disagreements(
        evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.HIGH, 80),
        evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.LOW, 20), List.of(otherRule));

    var result = EvaluationArbiter.decide(disagreements,
        Map.of("clarity", new ArbiterDecision.Chosen(ArbiterSide.A, "R5")));

    assertThat(result.hasDoubt()).isTrue();
  }

  @Test
  void aDisagreementWithoutAnyRuleIsDoubtAndNeedsNoModelCall() {
    var disagreements = EvaluationArbiter.disagreements(
        evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.HIGH, 80),
        evaluation(EvaluationLevel.LOW, 10, EvaluationLevel.HIGH, 80), List.of(R1));

    assertThat(disagreements).extracting(Disagreement::dimension).containsExactly("autonomy");
    assertThat(disagreements.get(0).hasRules()).isFalse();
    assertThat(EvaluationArbiter.needsModel(disagreements)).isFalse();

    // Aunque el modelo hubiera elegido, sin regla vigente no hay decisión.
    var result = EvaluationArbiter.decide(disagreements,
        Map.of("autonomy", new ArbiterDecision.Chosen(ArbiterSide.A, "R1")));
    assertThat(result.decisions().get("autonomy")).isInstanceOf(ArbiterDecision.Doubt.class);
  }

  @Test
  void aMissingProposalOrAnExplicitDoubtStaysDoubt() {
    var disagreements = EvaluationArbiter.disagreements(
        evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.HIGH, 80),
        evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.LOW, 20), List.of(R1));

    assertThat(EvaluationArbiter.decide(disagreements, Map.of()).doubtful()).containsExactly("clarity");
    var explicit = EvaluationArbiter.decide(disagreements, Map.of("clarity", new ArbiterDecision.Doubt("ambiguo")));
    assertThat(explicit.decisions().get("clarity")).isEqualTo(new ArbiterDecision.Doubt("ambiguo"));
  }

  @Test
  void teamsMustHaveEvaluatedTheSameDimensions() {
    var one = TeamEvaluation.of(List.of(new DimensionVerdict("autonomy", EvaluationLevel.LOW, 1, CITE)));

    assertThatThrownBy(() -> EvaluationArbiter.disagreements(
        one, evaluation(EvaluationLevel.HIGH, 90, EvaluationLevel.HIGH, 80), List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void decisionsAndRulesEnforceTheirInvariants() {
    assertThatThrownBy(() -> new ArbiterDecision.Chosen(null, "R1")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ArbiterDecision.Chosen(ArbiterSide.A, " ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ArbiterDecision.Doubt(" ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ArbiterRule(" ", null, "x")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ArbiterRule("R", null, " ")).isInstanceOf(IllegalArgumentException.class);
    assertThat(GENERAL.appliesTo("anything")).isTrue();
    assertThat(R1.appliesTo("autonomy")).isFalse();
    assertThat(ArbiterSide.parse("b")).contains(ArbiterSide.B);
    assertThat(ArbiterSide.parse(null)).isEmpty();
    assertThat(ArbiterSide.parse("C")).isEmpty();
  }

  private static String chosen(String extra) {
    return "{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":[{\"dimension\":\"clarity\",\"decision\":\"CHOSEN\","
        + "\"side\":\"A\"," + extra + "}]}";
  }

  @Test
  void aChosenWithoutReasonOrCitingOnlyP3InvalidatesTheResponse() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> ArbiterResponseParser.parse(chosen("\"rule\":\"D2\"")))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException.class)
        .hasMessageContaining("sin explicar el motivo");
    org.assertj.core.api.Assertions.assertThatThrownBy(
        () -> ArbiterResponseParser.parse(chosen("\"rule\":\"D2\",\"reason\":\"  \"")))
        .hasMessageContaining("reason");
    org.assertj.core.api.Assertions.assertThatThrownBy(
        () -> ArbiterResponseParser.parse(chosen("\"rule\":\"p3\",\"reason\":\"cumple el ancla\"")))
        .hasMessageContaining("solo P3");
    assertThat(ArbiterResponseParser.parse(chosen("\"rule\":\"D2\",\"reason\":\" Describe qué obtuvo. \"")).get("clarity"))
        .isEqualTo(new ArbiterDecision.Chosen(ArbiterSide.A, "D2", "Describe qué obtuvo."));
    assertThat(ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterReading
        .of(new ArbiterDecision.Chosen(ArbiterSide.A, "D2", "Porque sí.")).reason()).isEqualTo("Porque sí.");
  }

  @Test
  void parserReadsChosenAndDoubtAndDowngradesMalformedDecisionsToDoubt() {
    String json = "{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"clarity\",\"decision\":\"CHOSEN\",\"side\":\"a\",\"rule\":\"R1\",\"reason\":\"motivo\"},"
        + "{\"dimension\":\"autonomy\",\"decision\":\"DOUBT\",\"reason\":\"ambiguo\"},"
        + "{\"dimension\":\"d3\",\"decision\":\"CHOSEN\",\"side\":\"A\"},"
        + "{\"dimension\":\"d4\",\"decision\":\"DOUBT\"},"
        + "{\"dimension\":\"d5\",\"decision\":\"AVERAGE\"},"
        + "{\"decision\":\"DOUBT\",\"reason\":\"sin dimensión\"},"
        + "{\"dimension\":\"clarity\",\"decision\":\"DOUBT\",\"reason\":\"segunda, ignorada\"}]}";

    var parsed = ArbiterResponseParser.parse(json);

    assertThat(parsed.get("clarity")).isEqualTo(new ArbiterDecision.Chosen(ArbiterSide.A, "R1", "motivo"));
    assertThat(parsed.get("autonomy")).isEqualTo(new ArbiterDecision.Doubt("ambiguo"));
    assertThat(parsed.get("d3")).isInstanceOf(ArbiterDecision.Doubt.class);
    assertThat(parsed.get("d4")).isInstanceOf(ArbiterDecision.Doubt.class);
    assertThat(parsed.get("d5")).isInstanceOf(ArbiterDecision.Doubt.class);
    assertThat(parsed).hasSize(5);
  }

  @Test
  void parserRejectsAResponseThatIsNotTheEnvelope() {
    assertThatThrownBy(() -> ArbiterResponseParser.parse("x")).isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> ArbiterResponseParser.parse(null)).hasMessageContaining("vacía");
    assertThatThrownBy(() -> ArbiterResponseParser.parse("[1]")).hasMessageContaining("objeto");
    assertThatThrownBy(() -> ArbiterResponseParser.parse("{\"decisions\":[]}")).hasMessageContaining("schemaVersion");
    assertThatThrownBy(() -> ArbiterResponseParser.parse("{\"schemaVersion\":\"arbiter-1.0\"}"))
        .hasMessageContaining("decisions");
  }
}
