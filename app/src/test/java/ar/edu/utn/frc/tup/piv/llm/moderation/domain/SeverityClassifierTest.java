package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * H03-02: el {@link SeverityClassifier} mapea score → BAJA/MEDIA/ALTA con umbrales por proveedor,
 * probando los bordes exactos de cada umbral (CA1, CA2, CA8).
 */
class SeverityClassifierTest {

  private static final Map<String, SeverityThresholds> OMNIS = Map.of(
      "omni", new SeverityThresholds(0.50, 0.85),
      "default", new SeverityThresholds(0.50, 0.85));

  private final SeverityClassifier classifier = new SeverityClassifier(OMNIS);

  @Test
  void unmarkedResultIsAlwaysLow() {
    assertThat(classifier.severity(new ClassificationResult(0.9, false, "CLEAN", "omni")))
        .isEqualTo(ModerationSeverity.BAJA);
  }

  @Test
  void nullResultIsLow() {
    assertThat(classifier.severity(null)).isEqualTo(ModerationSeverity.BAJA);
  }

  @Test
  void blocksFollowsTheVerdictRuleBajaPublishesMediaAndAltaBlock() {
    assertThat(classifier.blocks(new ClassificationResult(0.9, false, "CLEAN", "omni"))).isFalse();
    assertThat(classifier.blocks(result(0.49))).isFalse();
    assertThat(classifier.blocks(result(0.50))).isTrue();
    assertThat(classifier.blocks(result(0.85))).isTrue();
    assertThat(classifier.blocks(null)).isFalse();
  }

  @Test
  void belowMediaIsLow() {
    assertThat(classifier.severity(result(0.49))).isEqualTo(ModerationSeverity.BAJA);
  }

  @Test
  void exactlyAtMediaIsMedium() {
    assertThat(classifier.severity(result(0.50))).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void betweenMediaAndAltaIsMedium() {
    assertThat(classifier.severity(result(0.84))).isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void exactlyAtAltaIsHigh() {
    assertThat(classifier.severity(result(0.85))).isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void aboveAltaIsHigh() {
    assertThat(classifier.severity(result(0.86))).isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void usesProviderSpecificThresholds() {
    SeverityClassifier perProvider = new SeverityClassifier(Map.of(
        "omni", new SeverityThresholds(0.50, 0.85),
        "perspective", new SeverityThresholds(0.30, 0.60)));

    // 0.55 con perspective (media=0.30, alta=0.60) => MEDIA; con omni (media=0.50) también MEDIA,
    // pero 0.65 con perspective => ALTA (alta=0.60), mientras que con omni sería MEDIA.
    assertThat(perProvider.severity(new ClassificationResult(0.65, true, "X", "perspective")))
        .isEqualTo(ModerationSeverity.ALTA);
    assertThat(perProvider.severity(new ClassificationResult(0.65, true, "X", "omni")))
        .isEqualTo(ModerationSeverity.MEDIA);
  }

  @Test
  void fallsBackToDefaultThresholdsForUnknownProvider() {
    SeverityClassifier classifierWithDefault = new SeverityClassifier(Map.of(
        "default", new SeverityThresholds(0.40, 0.70)));

    assertThat(classifierWithDefault.severity(new ClassificationResult(0.75, true, "X", "desconocido")))
        .isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void defaultThresholdsWhenNoConfigAtAll() {
    SeverityClassifier empty = new SeverityClassifier(Map.of());
    assertThat(empty.severity(new ClassificationResult(0.9, true, "X", "any")))
        .isEqualTo(ModerationSeverity.ALTA);
  }

  @Test
  void thresholdsValidateMediaNotGreaterThanAlta() {
    assertThatThrownBy(() -> new SeverityThresholds(0.9, 0.5))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void thresholdsClampScoreToRange() {
    assertThat(new SeverityThresholds(-1, 2).media()).isEqualTo(0.0);
    assertThat(new SeverityThresholds(-1, 2).alta()).isEqualTo(1.0);
  }

  private static ClassificationResult result(double score) {
    return new ClassificationResult(score, true, "OFFENSIVE", "omni");
  }
}