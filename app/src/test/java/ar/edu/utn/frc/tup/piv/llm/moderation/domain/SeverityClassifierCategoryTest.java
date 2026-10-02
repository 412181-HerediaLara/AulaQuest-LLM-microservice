package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-08 / H03-03: Llama Guard severity comes from its hazard category, not from its synthetic score, and the
 * threshold borders of score-based providers.
 */
class SeverityClassifierCategoryTest {

    private static final String LLAMA = "llama-guard";

    private final SeverityClassifier classifier = new SeverityClassifier(
            Map.of("omni", new SeverityThresholds(0.50, 0.85)),
            Map.of(LLAMA, Map.of("S1", ModerationSeverity.ALTA, "S10", ModerationSeverity.ALTA,
                    "S12", ModerationSeverity.MEDIA)));

    private static ClassificationResult llama(String category) {
        return ClassificationResult.block(category, 1.0, LLAMA);
    }

    @Test
    void mappedCategoryDecidesEvenWithTheSameSyntheticScore() {
        assertThat(classifier.severity(llama("S1"))).isEqualTo(ModerationSeverity.ALTA);
        assertThat(classifier.severity(llama("S12"))).isEqualTo(ModerationSeverity.MEDIA);
    }

    @Test
    void unmappedCategoryIsBlockedButNotEscalated() {
        assertThat(classifier.severity(llama("S6"))).isEqualTo(ModerationSeverity.MEDIA);
    }

    @Test
    void categoryMatchIgnoresCase() {
        assertThat(classifier.severity(llama("s10"))).isEqualTo(ModerationSeverity.ALTA);
    }

    @Test
    void safeVerdictIsLowWhateverTheMap() {
        assertThat(classifier.severity(ClassificationResult.allow(LLAMA))).isEqualTo(ModerationSeverity.BAJA);
    }

    @Test
    void providersWithoutCategoryMapStillUseThresholds() {
        assertThat(classifier.severity(ClassificationResult.block("S1", 0.60, "omni")))
                .isEqualTo(ModerationSeverity.MEDIA);
    }

    @Test
    void scoreJustBelowEachThresholdStaysInTheLowerLevel() {
        assertThat(classifier.severity(ClassificationResult.block("HARASSMENT", 0.4999, "omni")))
                .isEqualTo(ModerationSeverity.BAJA);
        assertThat(classifier.severity(ClassificationResult.block("HARASSMENT", 0.8499, "omni")))
                .isEqualTo(ModerationSeverity.MEDIA);
    }

    @Test
    void highScoreThatWasNotFlaggedIsLow() {
        assertThat(classifier.severity(new ClassificationResult(0.95, false, "CLEAN", "omni")))
                .isEqualTo(ModerationSeverity.BAJA);
    }
}
