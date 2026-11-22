package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDrift.Assessment;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDrift.Sample;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDrift.Thresholds;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CalibrationDriftTest {
  private static final Thresholds LIMITS =
      new Thresholds(20, 10, new BigDecimal("5"), new BigDecimal("20"));

  @Test
  void upheldIsZeroInTheFinalScoreAndEveryDimension() {
    Sample sample = Sample.upheld(List.of("clarity", "depth"));

    assertThat(sample.finalDistance()).isZero();
    assertThat(sample.dimensionDistances()).containsEntry("clarity", 0).containsEntry("depth", 0);
  }

  @Test
  void correctedMeasuresTheAbsoluteDistanceToTheOriginalAiScoreInBothDirections() {
    Sample lower = Sample.corrected(80, Map.of("clarity", 70, "depth", 90), 72, Map.of("clarity", 75, "depth", 60));
    Sample higher = Sample.corrected(60, Map.of("clarity", 50), 66, Map.of("clarity", 58));

    assertThat(lower.finalDistance()).isEqualTo(8);
    assertThat(lower.dimensionDistances()).containsEntry("clarity", 5).containsEntry("depth", 30);
    assertThat(higher.finalDistance()).isEqualTo(6);
    assertThat(higher.dimensionDistances()).containsEntry("clarity", 8);
  }

  @Test
  void aDimensionTheTeacherDoesNotReportCountsAsZero() {
    Sample sample = Sample.corrected(80, Map.of("clarity", 70), 75, Map.of());

    assertThat(sample.dimensionDistances()).containsEntry("clarity", 0);
  }

  @Test
  void negativeDistancesAreRejected() {
    assertThatThrownBy(() -> new Sample(-1, Map.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Sample(0, Map.of("clarity", -2))).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aMeanExactlyOnTheLimitIsNotDrift() {
    Assessment assessment = CalibrationDrift.assess(samples(10, 5), LIMITS);

    assertThat(assessment.meanFinalDistance()).isEqualByComparingTo("5");
    assertThat(assessment.drifting()).isFalse();
  }

  @Test
  void aMeanOverTheFinalLimitIsDrift() {
    Assessment assessment = CalibrationDrift.assess(samples(10, 6), LIMITS);

    assertThat(assessment.finalExceeded()).isTrue();
    assertThat(assessment.drifting()).isTrue();
  }

  @Test
  void upheldCorrectionsPullTheMeanDown() {
    List<Sample> window = new ArrayList<>(samples(5, 10));
    window.addAll(java.util.Collections.nCopies(5, Sample.upheld(List.of("clarity"))));

    Assessment assessment = CalibrationDrift.assess(window, LIMITS);

    assertThat(assessment.meanFinalDistance()).isEqualByComparingTo("5");
    assertThat(assessment.drifting()).isFalse();
  }

  @Test
  void aDimensionMeanOverItsLimitIsDriftEvenWithAGoodFinalScore() {
    List<Sample> window = java.util.Collections.nCopies(10, new Sample(1, Map.of("clarity", 21, "depth", 3)));

    Assessment assessment = CalibrationDrift.assess(window, LIMITS);

    assertThat(assessment.finalExceeded()).isFalse();
    assertThat(assessment.exceededDimensions()).containsExactly("clarity");
    assertThat(assessment.drifting()).isTrue();
  }

  @Test
  void aDimensionMeanOnItsLimitIsNotDrift() {
    List<Sample> window = java.util.Collections.nCopies(10, new Sample(1, Map.of("clarity", 20)));

    assertThat(CalibrationDrift.assess(window, LIMITS).drifting()).isFalse();
  }

  @Test
  void fewerThanTheMinimumNeverConcludesDriftHoweverBigTheDistance() {
    Assessment assessment = CalibrationDrift.assess(samples(9, 60), LIMITS);

    assertThat(assessment.enoughSamples()).isFalse();
    assertThat(assessment.finalExceeded()).isTrue();
    assertThat(assessment.drifting()).isFalse();
  }

  @Test
  void anEmptyWindowMeasuresNothing() {
    Assessment assessment = CalibrationDrift.assess(List.of(), LIMITS);

    assertThat(assessment.sampleCount()).isZero();
    assertThat(assessment.drifting()).isFalse();
  }

  @Test
  void onlyTheMostRecentCorrectionsOfTheWindowCount() {
    List<Sample> window = new ArrayList<>(samples(20, 0));
    window.addAll(samples(10, 50));

    Assessment assessment = CalibrationDrift.assess(window, LIMITS);

    assertThat(assessment.sampleCount()).isEqualTo(20);
    assertThat(assessment.meanFinalDistance()).isEqualByComparingTo("0");
  }

  @Test
  void thresholdsNeedAWindowThatFitsTheMinimum() {
    assertThatThrownBy(() -> new Thresholds(5, 10, BigDecimal.ONE, BigDecimal.ONE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Thresholds(5, 0, BigDecimal.ONE, BigDecimal.ONE))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Thresholds(5, 5, BigDecimal.valueOf(-1), BigDecimal.ONE))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static List<Sample> samples(int count, int finalDistance) {
    return java.util.Collections.nCopies(count, new Sample(finalDistance, Map.of("clarity", finalDistance)));
  }
}
