package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholdCalibrator;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** H05-05: the service compares what the calibrator recommends with the configured severity. */
class ModerationSeverityCalibrationServiceTest {

  private static final List<SeverityCalibrationCase> CASES = List.of(
      new SeverityCalibrationCase("m1", ModerationSeverity.MEDIA),
      new SeverityCalibrationCase("a1", ModerationSeverity.ALTA),
      new SeverityCalibrationCase("b1", ModerationSeverity.BAJA));
  private static final Map<String, ClassificationResult> SCORES = Map.of(
      "m1", new ClassificationResult(0.60, true, "HARASSMENT", "omni"),
      "a1", new ClassificationResult(0.90, true, "HARASSMENT", "omni"),
      "b1", new ClassificationResult(0.30, true, "HARASSMENT", "omni"));
  private static final Map<String, ClassificationResult> CATEGORIES = Map.of(
      "m1", new ClassificationResult(1.0, true, "INSULT", "sg"),
      "a1", new ClassificationResult(1.0, true, "THREAT", "sg"),
      "b1", ClassificationResult.allow("sg"));

  private static SeverityClassifier configured(double media, double alta, ModerationSeverity insult) {
    return new SeverityClassifier(
        Map.of("omni", new SeverityThresholds(media, alta)),
        Map.of("sg", Map.of("INSULT", insult, "THREAT", ModerationSeverity.ALTA)));
  }

  @Test
  void thresholdsMatchOnlyWhenTheYmlHoldsTheRecommendedValues() {
    ModerationSeverityCalibrationService stale =
        new ModerationSeverityCalibrationService(configured(0.50, 0.85, ModerationSeverity.MEDIA));
    SeverityCalibrationResult result = stale.calibrate("omni", CASES, SCORES);

    assertThat(result.thresholds()).isEqualTo(new SeverityThresholds(0.31, 0.61));
    assertThat(stale.matchesConfiguration(result)).isFalse();
    assertThat(new ModerationSeverityCalibrationService(configured(0.31, 0.61, ModerationSeverity.MEDIA))
        .matchesConfiguration(result)).isTrue();
    assertThat(new ModerationSeverityCalibrationService(configured(0.31, 0.70, ModerationSeverity.MEDIA))
        .matchesConfiguration(result)).isFalse();
  }

  @Test
  void aCategoryProviderMatchesOnlyWithTheRecommendedMap() {
    ModerationSeverityCalibrationService current =
        new ModerationSeverityCalibrationService(configured(0.50, 0.85, ModerationSeverity.MEDIA));
    SeverityCalibrationResult result = current.calibrate("sg", CASES, CATEGORIES);

    assertThat(result.byCategory()).isTrue();
    assertThat(current.matchesConfiguration(result)).isTrue();
    assertThat(new ModerationSeverityCalibrationService(configured(0.50, 0.85, ModerationSeverity.ALTA))
        .matchesConfiguration(result)).isFalse();
    assertThat(new ModerationSeverityCalibrationService(
        new SeverityClassifier(Map.of("sg", new SeverityThresholds(0.5, 0.85))))
        .matchesConfiguration(result)).isFalse();
  }

  @Test
  void needsTheConfigurationAndTheCalibrator() {
    assertThatThrownBy(() -> new ModerationSeverityCalibrationService(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ModerationSeverityCalibrationService(
        configured(0.5, 0.85, ModerationSeverity.MEDIA), (SeverityThresholdCalibrator) null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
