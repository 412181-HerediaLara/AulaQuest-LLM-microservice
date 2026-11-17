package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import org.junit.jupiter.api.Test;

class CalibrationInferencePolicyTest {
  @Test
  void resolvesCapabilityDrivenSettingsWithoutProviderNames() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3));
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, true), new CalibrationModelCapabilities.Features(true, true, true, true));
    var resolved = policy.resolve(caps, 42L);
    assertThat(resolved.settings().policyVersion()).isEqualTo("v2");
    assertThat(resolved.settings().temperature()).isZero();
    assertThat(resolved.settings().topP()).isEqualTo(1d);
    assertThat(resolved.settings().topK()).isNull();
    assertThat(resolved.settings().seed()).isEqualTo(42L);
    assertThat(resolved.settings().structuredJson()).isTrue();
    assertThat(resolved.settings().maxOutputTokens()).isEqualTo(4096);
  }

  @Test
  void requestsStructuredJsonOnlyWhenTheModelSupportsIt() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3));
    var supported = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false),
        new CalibrationModelCapabilities.Features(false, false, true, false));
    var unsupported = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false),
        new CalibrationModelCapabilities.Features(false, false, false, false));

    assertThat(policy.resolve(supported, 1L).settings().structuredJson()).isTrue();
    assertThat(policy.resolve(supported, 1L).auditView()).containsEntry("structuredJson", true);
    assertThat(policy.resolve(unsupported, 1L).settings().structuredJson()).isFalse();
    assertThat(policy.resolve(unsupported, 1L).auditView()).containsEntry("structuredJson", false);
  }

  @Test
  void leavesUnsupportedCapabilitiesAsNull() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3));
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false), new CalibrationModelCapabilities.Features(false, false, false, false));
    var resolved = policy.resolve(caps, 7L);
    assertThat(resolved.settings().structuredJson()).isFalse();
    assertThat(resolved.settings().temperature()).isNull();
    assertThat(resolved.settings().topP()).isNull();
    assertThat(resolved.settings().seed()).isNull();
    assertThat(resolved.capabilities()).isSameAs(caps);
  }

  @Test
  void auditViewIsAnImmutableSnapshot() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3));
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, false, true), new CalibrationModelCapabilities.Features(false, true, false, false));
    var view = policy.resolve(caps, 3L).auditView();
    assertThat(view)
        .containsKeys(
            "version",
            "temperature",
            "topP",
            "topK",
            "seed",
            "structuredJson",
            "maxOutputTokens",
            "capabilities");
    assertThat(view.get("capabilities")).isSameAs(caps);
    assertThatThrownBy(() -> view.put("extra", 1))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void usesTheConfiguredCalibrationOutputCap() {
    var caps = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(false, false, false, false), new CalibrationModelCapabilities.Features(false, false, false, false));
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3, 15, 5, 8192));
    assertThat(policy.resolve(caps, 1L).settings().maxOutputTokens()).isEqualTo(8192);
  }
}
