package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EvaluationProfileTest {
  private final ObjectMapper json = new ObjectMapper();

  private static EvaluationProfile profile() {
    return new EvaluationProfile("none", 8192, Duration.ofSeconds(90), true, 42L, StagedScoringRule.defaults());
  }

  @Test
  void roundTripsThroughJson() throws Exception {
    var written = json.writeValueAsString(profile().toAuditMap());

    Map<String, Object> read = json.readValue(written, new TypeReference<>() { });

    assertThat(EvaluationProfile.fromAuditMap(read)).isEqualTo(profile());
    assertThat(read).containsEntry("version", "v3").containsEntry("callTimeoutMs", 90_000);
  }

  @Test
  void aProfileWithoutReasoningEffortRoundTripsToNull() throws Exception {
    var original = new EvaluationProfile(null, 512, Duration.ofMillis(1), false, -7L, StagedScoringRule.fixed(5, 15));

    Map<String, Object> read = json.readValue(json.writeValueAsString(original.toAuditMap()), new TypeReference<>() { });

    assertThat(EvaluationProfile.fromAuditMap(read)).isEqualTo(original);
  }

  @Test
  void normalizesTheEffort() {
    assertThat(new EvaluationProfile(" HIGH ", 512, Duration.ofSeconds(1), false, 0, StagedScoringRule.defaults())
        .reasoningEffort()).isEqualTo("high");
  }

  @Test
  void validatesTheRanges() {
    var rule = StagedScoringRule.defaults();
    var timeout = Duration.ofSeconds(1);
    assertThatThrownBy(() -> new EvaluationProfile("max", 8192, timeout, true, 0, rule))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new EvaluationProfile("none", 511, timeout, true, 0, rule))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new EvaluationProfile("none", 16_385, timeout, true, 0, rule))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new EvaluationProfile("none", 8192, Duration.ZERO, true, 0, rule))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new EvaluationProfile("none", 8192, Duration.ofSeconds(-1), true, 0, rule))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new EvaluationProfile("none", 8192, null, true, 0, rule))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new EvaluationProfile("none", 8192, timeout, true, 0, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void readingRejectsAnotherVersionOrMissingData() {
    assertThatThrownBy(() -> EvaluationProfile.fromAuditMap(Map.of("version", "v2")))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("v2");
    assertThatThrownBy(() -> EvaluationProfile.fromAuditMap(Map.of("version", "v3")))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rule");
    var withoutNumber = profile().toAuditMap().entrySet().stream()
        .filter(entry -> !"seedBase".equals(entry.getKey()))
        .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    assertThatThrownBy(() -> EvaluationProfile.fromAuditMap(withoutNumber))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("seedBase");
  }

  @Test
  void theAuditViewOfTheCalibrationCarriesTheV3ProfileBuiltFromTheProperties() {
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, false),
        new CalibrationModelCapabilities.Features(false, false, true, false));
    var properties = new CalibrationRepetitionProperties(5, 20, 5, 8192, 1, "none");
    var policy = new CalibrationInferencePolicy(properties,
        new CalibrationTimingProperties(30_000, 1_200_000L), new StagedScoringProperties(2, 5, 10, 20));

    var settings = policy.resolve(caps, 77L);
    @SuppressWarnings("unchecked")
    var written = (Map<String, Object>) settings.auditView().get("profile");

    assertThat(settings.profile()).isEqualTo(
        new EvaluationProfile("none", 8192, Duration.ofSeconds(30), true, 77L, StagedScoringRule.defaults()));
    assertThat(EvaluationProfile.fromAuditMap(written)).isEqualTo(settings.profile());
    assertThat(written).containsEntry("version", "v3");
  }

  @Test
  void withoutStagedPropertiesTheProfileCarriesTheFixedRule() {
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false),
        new CalibrationModelCapabilities.Features(false, false, false, false));

    var profile = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3)).resolve(caps, 1L).profile();

    assertThat(profile.rule()).isEqualTo(StagedScoringRule.fixed(3, 20));
    assertThat(profile.temperatureZero()).isFalse();
    assertThat(profile.reasoningEffort()).isNull();
  }
}
