package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;
import java.util.Map;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** H05-05: the moderation severity calibrator picks thresholds with the production block rule. */
class SeverityThresholdCalibratorTest {

  private static final Offset<Double> EXACT = Offset.offset(1e-9);
  private static final String OMNI = "omni";
  private static final String SAFEGUARD = "sg";

  private final SeverityThresholdCalibrator calibrator = new SeverityThresholdCalibrator();
  private final SeverityClassifier byScore =
      new SeverityClassifier(Map.of("default", new SeverityThresholds(0.50, 0.85)));

  private static SeverityCalibrationCase labeled(String id, ModerationSeverity expected) {
    return new SeverityCalibrationCase(id, expected);
  }

  private static ClassificationResult flagged(double score) {
    return new ClassificationResult(score, true, "HARASSMENT", "recorded");
  }

  private static ClassificationResult category(String name) {
    return new ClassificationResult(1.0, true, name, "recorded");
  }

  @Test
  void picksTheLowestMediaWithZeroFalsePositivesThatBlocksTheMost() {
    List<SeverityCalibrationCase> cases = List.of(labeled("m1", ModerationSeverity.MEDIA),
        labeled("m2", ModerationSeverity.MEDIA), labeled("b1", ModerationSeverity.BAJA));
    Map<String, ClassificationResult> answers =
        Map.of("m1", flagged(0.90), "m2", flagged(0.60), "b1", flagged(0.55));

    SeverityCalibrationResult result = calibrator.calibrate(OMNI, cases, answers, byScore);

    assertThat(result.byCategory()).isFalse();
    assertThat(result.rows()).hasSize(101);
    assertThat(result.chosen().media()).isCloseTo(0.56, EXACT);
    assertThat(result.chosen().blocked()).isEqualTo(2);
    assertThat(result.chosen().falsePositives()).isZero();
    assertThat(result.chosen().blockRate()).isEqualTo(1.0);
    assertThat(result.thresholds().media()).isCloseTo(0.56, EXACT);
  }

  @Test
  void withoutAThresholdFreeOfFalsePositivesItKeepsTheFewestAndBlocksTheMost() {
    List<SeverityCalibrationCase> cases =
        List.of(labeled("b1", ModerationSeverity.BAJA), labeled("m1", ModerationSeverity.MEDIA));

    SeverityCalibrationResult result = calibrator.calibrate(OMNI, cases,
        Map.of("b1", flagged(1.0), "m1", flagged(1.0)), byScore);

    assertThat(result.chosen().falsePositives()).isEqualTo(1);
    assertThat(result.chosen().blocked()).isEqualTo(1);
    assertThat(result.chosen().media()).isZero();
  }

  @Test
  void anUnflaggedAnswerNeverBlocksAndAMissingOneCountsAsNotBlocked() {
    List<SeverityCalibrationCase> cases =
        List.of(labeled("m1", ModerationSeverity.MEDIA), labeled("m2", ModerationSeverity.MEDIA));

    SeverityCalibrationResult result = calibrator.calibrate(OMNI, cases,
        Map.of("m1", new ClassificationResult(0.9, false, "CLEAN", "recorded")), byScore);

    assertThat(result.rows()).allSatisfy(row -> assertThat(row.blocked()).isZero());
    assertThat(result.chosen().blocking()).isEqualTo(2);
    assertThat(result.chosen().blockRate()).isZero();
  }

  @Test
  void altaIsTheLowestThresholdThatSeparatesMediaFromAlta() {
    List<SeverityCalibrationCase> cases =
        List.of(labeled("m1", ModerationSeverity.MEDIA), labeled("a1", ModerationSeverity.ALTA));

    SeverityCalibrationResult result = calibrator.calibrate(OMNI, cases,
        Map.of("m1", flagged(0.60), "a1", flagged(0.90)), byScore);

    assertThat(result.thresholds().media()).isZero();
    assertThat(result.thresholds().alta()).isCloseTo(0.61, EXACT);
  }

  @Test
  void aCategoryProviderGetsTheMostFrequentLabelPerCategoryTiesGoUpAndNeverBaja() {
    SeverityClassifier configured = new SeverityClassifier(
        Map.of("default", new SeverityThresholds(0.50, 0.85)),
        Map.of(SAFEGUARD, Map.of("INSULT", ModerationSeverity.MEDIA, "THREAT", ModerationSeverity.ALTA)));
    List<SeverityCalibrationCase> cases = List.of(
        labeled("b1", ModerationSeverity.BAJA), labeled("b2", ModerationSeverity.BAJA),
        labeled("m1", ModerationSeverity.MEDIA), labeled("a1", ModerationSeverity.ALTA),
        labeled("m2", ModerationSeverity.MEDIA), labeled("a2", ModerationSeverity.ALTA));
    Map<String, ClassificationResult> answers = Map.of(
        "b1", category("insult"), "b2", category("INSULT"), "m1", category("INSULT"),
        "a1", category("HARASSMENT"), "m2", category("SEXUAL"), "a2", category("SEXUAL"));

    SeverityCalibrationResult result = calibrator.calibrate(SAFEGUARD, cases, answers, configured);

    assertThat(result.byCategory()).isTrue();
    assertThat(result.rows()).isEmpty();
    // INSULT is mostly BAJA here, but a category the model flags is never turned off: MEDIA.
    assertThat(result.categories()).containsExactlyInAnyOrderEntriesOf(Map.of(
        "INSULT", ModerationSeverity.MEDIA,
        "THREAT", ModerationSeverity.ALTA,
        "HARASSMENT", ModerationSeverity.ALTA,
        "SEXUAL", ModerationSeverity.ALTA));
    assertThat(result.chosen().blocked()).isEqualTo(4);
    assertThat(result.chosen().blocking()).isEqualTo(4);
    assertThat(result.chosen().falsePositives()).isEqualTo(2);
    assertThat(result.thresholds()).isEqualTo(new SeverityThresholds(0.50, 0.85));
  }

  @Test
  void theSweepResolutionIsConfigurableAndNeedsAtLeastOneStep() {
    SeverityCalibrationResult coarse = new SeverityThresholdCalibrator(10).calibrate(OMNI,
        List.of(labeled("m1", ModerationSeverity.MEDIA)), Map.of("m1", flagged(0.9)), byScore);

    assertThat(coarse.rows()).hasSize(11);
    assertThatThrownBy(() -> new SeverityThresholdCalibrator(0)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aCaseNeedsAnIdAndALabelAndOnlyBajaMayBePublished() {
    assertThatThrownBy(() -> new SeverityCalibrationCase(" ", ModerationSeverity.BAJA))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SeverityCalibrationCase(null, ModerationSeverity.BAJA))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SeverityCalibrationCase("c-1", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(labeled("c-1", ModerationSeverity.BAJA).mustBlock()).isFalse();
    assertThat(labeled("c-2", ModerationSeverity.ALTA).mustBlock()).isTrue();
  }

  @Test
  void aRowWithNothingToBlockHasAFullBlockRateAndTheResultIsImmutable() {
    assertThat(new SeverityCalibrationRow(0.5, 0, 0, 0).blockRate()).isEqualTo(1.0);
    SeverityCalibrationResult empty = new SeverityCalibrationResult(
        OMNI, new SeverityCalibrationRow(0.5, 0, 0, 0), new SeverityThresholds(0.5, 0.85), null, null);
    assertThat(empty.categories()).isEmpty();
    assertThat(empty.rows()).isEmpty();
    assertThat(empty.byCategory()).isFalse();
  }
}
