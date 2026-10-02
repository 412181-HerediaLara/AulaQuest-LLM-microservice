package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * H03-02: el {@link ModerationSeverityProperties} lee los umbrales por proveedor desde
 * {@code llm.moderation.severity} y expone un {@link SeverityClassifier} con ellos.
 */
class ModerationSeverityPropertiesTest {

    @Test
    void classifierUsesConfiguredPerProviderThresholds() {
        ModerationSeverityProperties props = new ModerationSeverityProperties();
        Map<String, SeverityThresholds> providers = new HashMap<>();
        providers.put("omni", new SeverityThresholds(0.50, 0.85));
        providers.put("default", new SeverityThresholds(0.50, 0.85));
        props.setProviders(providers);

        var classifier = props.classifier();
        assertThat(classifier.severity(new ClassificationResult(0.9, true, "OFFENSIVE", "omni")))
                .isEqualTo(ModerationSeverity.ALTA);
        assertThat(classifier.severity(new ClassificationResult(0.6, true, "OFFENSIVE", "omni")))
                .isEqualTo(ModerationSeverity.MEDIA);
    }

    @Test
    void defaultProvidersMapIsEmptyUntilSet() {
        ModerationSeverityProperties props = new ModerationSeverityProperties();
        assertThat(props.getProviders()).isEmpty();
    }

    @Test
    void setProvidersWithNullNormalizesToEmptyMap() {
        ModerationSeverityProperties props = new ModerationSeverityProperties();
        props.setProviders(null);
        assertThat(props.getProviders()).isEmpty();
        assertThat(props.classifier()).isNotNull();
    }

    @Test
    void providerKeysMatchTheAdaptersReportedProviders() {
        // H05-05 prerequisite: severity keys must match the provider reported by each adapter (H04-02).
        ModerationSeverityProperties props = new ModerationSeverityProperties();
        Map<String, SeverityThresholds> providers = new HashMap<>();
        providers.put("omni-moderation", new SeverityThresholds(0.50, 0.85));
        providers.put("llama-guard", new SeverityThresholds(0.50, 0.85));
        providers.put("default", new SeverityThresholds(0.50, 0.85));
        props.setProviders(providers);

        var classifier = props.classifier();
        assertThat(classifier.severity(new ClassificationResult(0.9, true, "OFFENSIVE", "omni-moderation")))
                .isEqualTo(ModerationSeverity.ALTA);
        assertThat(classifier.severity(new ClassificationResult(0.9, true, "OFFENSIVE", "llama-guard")))
                .isEqualTo(ModerationSeverity.ALTA);
        // Sin umbrales para un provider desconocido cae al default.
        assertThat(classifier.severity(new ClassificationResult(0.9, true, "X", "desconocido")))
                .isEqualTo(ModerationSeverity.ALTA);
    }
}